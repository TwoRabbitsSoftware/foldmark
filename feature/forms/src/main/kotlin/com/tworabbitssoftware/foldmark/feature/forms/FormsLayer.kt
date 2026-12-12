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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import com.tworabbitssoftware.foldmark.feature.viewer.paper
import com.tworabbitssoftware.foldmark.feature.viewer.shown
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import com.tworabbitssoftware.foldmark.ui.design.pageAreaInsets
import com.tworabbitssoftware.foldmark.ui.design.rememberFieldValue
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val field = controller.activeField
    // the viewer brings a field into the middle of the page area, which the keyboard has made smaller
    LaunchedEffect(controller, session, viewer) {
        controller.reveal = { page, rect ->
            // the field is centred in what the bar at the bottom leaves, not in the whole area (WO-24 phase B: it ended under the bar): the rectangle is extended downwards by what the bar covers, which moves the centre
            // the viewer uses to where the middle of the free part is
            val cover = viewer.bottomBarCoverPx
            val a = viewer.pointInRoot(page, rect.left, rect.top)
            val b = viewer.pointInRoot(page, rect.left, rect.bottom)
            val pxPerPt = if (a != null && b != null && rect.bottom > rect.top) (b.y - a.y) / (rect.bottom - rect.top) else 0f
            val extraPt = if (cover > 0f && pxPerPt > 0f) cover / pxPerPt else 0f
            viewer.revealRect(session, page, rect.left, rect.top, rect.right, rect.bottom + extraPt)
        }
    }
    // the bar comes after the field is made active and moves (the keyboard slides in, a choice list grows, a message comes): whenever its top edge or its height changes, the field is centred in what is left again
    // and then LOOKED AT (WO-24 phase B round 3): its lower edge must be above the top of the bar, 8 dp clear; what is missing is made by a scroll of the list, up to three times, never so far that the field's top
    // leaves the area. One effect: a change of the bar cancels the steps of the one before (the logs of round 3 showed steps of old bars moving the page against the new one).
    // the bar's top edge is read live (viewer.barTopNow()): after the field is asked for the keyboard slides in and the bar moves up, and the value the layout callback had left was the old one. The steps run for about
    // two seconds: whenever the bar has moved the field is centred again, and each step measures the field's lower edge against the bar's top (8 dp clear) and scrolls the list the rest of the way, never so far
    // that the field's top leaves the area (a field taller than the free space shows its top).
    // ONE effect for the whole life of the layer, and the steps run in collectLatest: a change of the active field, of the bar's top edge or of its height cancels the steps of the one before and starts them again.
    // (WO-24 phase B round 4: an effect keyed on the field and the bar was started, and cancelled without a restart, when the keyboard came, for the last field of the last page; the logs show its steps stop there.)
    // The steps only measure and move the list: no reveal here (it asks the engine for the page's size, which does not come back while the engine is busy with the entry just typed).
    LaunchedEffect(controller, viewer) {
        snapshotFlow { Triple(controller.activeField?.let { it.id to it.page }, viewer.bottomBarTopPx.roundToInt().takeIf { viewer.bottomBarTopPx != Float.POSITIVE_INFINITY }, viewer.bottomBarCoverPx.roundToInt()) }
            .collectLatest { _ ->
                val f = controller.activeField ?: return@collectLatest
                viewer.note { "'${f.label}' steps start (cover ${viewer.bottomBarCoverPx.toInt()}, bar ${viewer.bottomBarTopPx.toInt()})" }
                repeat(12) { step ->
                    delay(150)
                    if (viewer.barTopNow() == Float.POSITIVE_INFINITY) {
                        viewer.note { "'${f.label}' step ${step + 1}: no bar" }
                        return@repeat
                    }
                    val top = viewer.pointInRoot(f.page, f.rect.left, f.rect.top)
                    val bottom = viewer.pointInRoot(f.page, f.rect.right, f.rect.bottom)
                    val live = viewer.barTopNow()
                    if (top == null || bottom == null || live == Float.POSITIVE_INFINITY) {
                        viewer.note { "'${f.label}' step ${step + 1}: the field is not on a laid-out page yet (top ${top?.y?.toInt()} bottom ${bottom?.y?.toInt()} bar ${live.toInt()})" }
                        return@repeat
                    }
                    val over = bottom.y - (live - with(density) { 8.dp.toPx() })
                    val room = top.y - origin.y // how far the field's top can still go up and stay in the area
                    val move = minOf(over, room)
                    viewer.note { "'${f.label}' step ${step + 1}: field top ${top.y.toInt()} bottom ${bottom.y.toInt()}, bar top ${live.toInt()} (callback ${viewer.bottomBarTopPx.toInt()}), cover ${viewer.bottomBarCoverPx.toInt()} px, area origin ${origin.y.toInt()} height ${area.height}, over ${over.toInt()} room ${room.toInt()} move ${move.toInt()}" }
                    if (move > 2f) viewer.scrollByPx(move)
                }
            }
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
        // what stands at the bottom tells the viewer where its top edge is: the page pill's stack stands above it (WO-24 phase B)
        DisposableEffect(viewer) { onDispose { viewer.bottomBarTopPx = Float.POSITIVE_INFINITY; viewer.bottomBarCoverPx = 0f; viewer.formsEditing = false } }
        SideEffect { viewer.formsEditing = controller.editing && field != null }
        Column(
            // the bottom too: with no keyboard (a check box, a choice) the bar stood under the 3-button navigation bar, its Next under Back (day 8, the realme). The page area's insets leave the keyboard out and count
            // only the part of the bar inside the window, and the keyboard's own padding (the Row above, while a field is edited) has used them up, so above the keyboard the bar stays where it was
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clearOfSystemBars(WindowInsetsSides.Horizontal).windowInsetsPadding(pageAreaInsets.only(WindowInsetsSides.Bottom))
                .onGloballyPositioned {
                    viewer.barCoordinates = it
                    viewer.bottomBarTopPx = if (it.size.height > 0) it.positionInRoot().y else Float.POSITIVE_INFINITY
                    viewer.bottomBarCoverPx = it.size.height.toFloat()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            controller.message?.let { FormMessageLine(it, onGone = controller::clearMessage) }
            val bar = controller.barState()
            // the pick list closed and the field is still the one being filled: the focus goes to the field's place in the bar
            val fieldFocus = remember { FocusRequester() }
            var backToField by remember { mutableStateOf(false) }
            if (controller.sheetOpen) {
                val sheetField = controller.sheetField()
                if (sheetField != null && bar != null) {
                    ChoiceSheet(
                        field = sheetField, position = bar.position, count = bar.count,
                        onChosen = { value -> scope.launch { controller.choose(value) } },
                        onTyped = { text -> scope.launch { controller.typedOwn(text) } },
                        onClose = { controller.closeSheet(); backToField = true },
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
                    fieldFocus = fieldFocus,
                )
                LaunchedEffect(backToField) {
                    if (backToField) {
                        runCatching { fieldFocus.requestFocus() }
                        backToField = false
                    }
                }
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
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val across = rememberKeyboardAcrossTurns() // K10: a turn or a fold gives the keyboard back
    var arriving by remember { mutableStateOf(true) }
    LaunchedEffect(field.id) {
        runCatching { focus.requestFocus() }
        if (!arriving) across.release() // the next field of the form
        if (!across.held) keyboard?.show() // a keyboard put away before a turn stays away
        arriving = false
    }
    val (value, onValue) = rememberFieldValue(controller.draft, field.id.value)
    val label = field.label
    Box(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
            // F-20 (MIN-2 of rq-a32a5c14b85f): the box follows the page colours (its paper and its text, as MuPDF will draw the value after Done); its outline is Foldmark's own
            .background(viewer.pageColors.paper(colors.page), RoundedCornerShape(4.dp))
            .border(BorderStroke(2.dp, colors.accent), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(FormTags.EDITOR),
        contentAlignment = if (field.multiline) Alignment.TopStart else Alignment.CenterStart,
    ) {
        HeldKeyboard(across) {
            BasicTextField(
                value = value,
                onValueChange = {
                    onValue(it)
                    if (it.text != controller.draft) controller.typed(it.text)
                },
                singleLine = !field.multiline,
                textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(color = viewer.pageColors.shown(androidx.compose.ui.graphics.Color(0xFF15171C))),
                cursorBrush = SolidColor(colors.accent),
                visualTransformation = if (field.password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (field.password) KeyboardType.Password else KeyboardType.Text,
                    imeAction = if (field.multiline) ImeAction.Default else ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { scope.launch { controller.done() } }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).then(across.modifier)
                    .onPreviewKeyEvent { event ->
                        // Tab and Shift+Tab move the focus on, also out of a multi-line field (which would take the Tab as a character): the keyboard, and Switch Access with it, can leave the editor
                        if (event.key == Key.Tab) {
                            if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                            true
                        } else false
                    }
                    .testTag(FormTags.EDITOR_INPUT).semantics { contentDescription = label },
            )
        }
    }
}

/** A check box that is the active field, for the bar to switch (a screen reader has no frame to touch). */
@Composable
private fun CheckBoxAction(on: Boolean, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(Modifier.fillMaxWidth().background(colors.bar).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
        // the button is named by what it does (Check / Uncheck) and says what the box is now (Ticked / Not ticked)
        TextButton48(stringResource(if (on) R.string.form_uncheck else R.string.form_check), FormTags.CHECK, colors.accent, onClick, state = stringResource(if (on) R.string.form_state_ticked else R.string.form_state_not_ticked))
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
