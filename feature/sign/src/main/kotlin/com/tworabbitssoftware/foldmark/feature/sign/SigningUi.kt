// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SavedSignature
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.rememberFieldValue
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns

/** Test tags of the signing screens (the tests, the real-touch tests and the Accessibility checks find the controls by them). */
object SignTags {
    const val PAD = "sign-pad-sheet"
    const val PAD_CLOSE = "sign-pad-close"
    const val TAB_DRAW = "sign-tab-draw"
    const val TAB_TYPE = "sign-tab-type"
    const val CANVAS = "sign-pad-canvas"
    const val UNDO = "sign-undo-stroke"
    const val CLEAR = "sign-clear"
    const val NAME = "sign-name-field"
    const val SAVE_BOX = "sign-save-for-next-time"
    const val PICTURE_NOTE = "sign-picture-note"
    const val CANCEL = "sign-cancel"
    const val DONE = "sign-done"
    const val NOTE_NO_STYLE = "sign-note-no-style"
    const val NOTE_NO_FONT = "sign-note-no-font"
    const val REMOVE_LETTERS = "sign-remove-letters"
    const val DRAW_INSTEAD = "sign-draw-instead"

    fun style(style: TypeStyle) = "sign-style-${style.key}"

    fun styleReason(style: TypeStyle) = "sign-style-reason-${style.key}"

    const val PICKER = "sign-picker-sheet"
    const val PICKER_CLOSE = "sign-picker-close"
    const val PICKER_MANAGE = "sign-picker-manage"
    const val PICKER_NEW = "sign-picker-new"
    const val PICKER_PRIVATE = "sign-picker-private"

    fun saved(id: String) = "sign-saved-$id"

    const val ABOUT = "sign-about-drawn"
    const val ABOUT_OK = "sign-about-ok"
    const val ABOUT_TITLE = "sign-about-title"
    const val ABOUT_BODY = "sign-about-body"
    const val ABOUT_LEARN_MORE = "sign-about-learn-more"

    const val NOTICE = "sign-notice"
    const val NOTICE_OK = "sign-notice-ok"
}

/**
 * The signing flow as the window shows it: **SH-08** (the picker) or **S-07** (the pad) as a sheet over the page, **D-16** as a dialog, and the short notice that follows. Put it once in the window;
 * it draws nothing while [SigningController.screen] is hidden and no notice is waiting. [onManage] opens S-06's saved signatures (SH-08's Manage).
 */
@Composable
fun SigningHost(controller: SigningController, onManage: () -> Unit, modifier: Modifier = Modifier) {
    when (val screen = controller.screen) {
        SignScreen.Hidden -> Unit
        SignScreen.Picker -> SignaturePickerSheet(controller, onManage)
        is SignScreen.Pad -> SigningPadSheet(controller, screen)
        SignScreen.AboutDrawn -> AboutDrawnSignaturesDialog(controller)
    }
    controller.notice?.let { SignNoticeBar(it, controller::dismissNotice, modifier) }
}

// ---------------------------------------------------------------- S-07

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SigningPadSheet(controller: SigningController, pad: SignScreen.Pad) {
    val colors = FoldmarkTheme.colors
    val model = pad.model
    val title = stringResource(if (model.kind == SignatureKind.Initials) R.string.pad_title_initials else R.string.pad_title_signature)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = controller::cancel,
        sheetState = sheetState,
        containerColor = colors.bar,
        contentColor = colors.text,
        // the grabber of the design is a picture drawn in the content (the default handle is a 32 dp control: a touch target that is too small), and the sheet reaches the bottom edge of the window
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        modifier = Modifier.testTag(SignTags.PAD).semantics { paneTitle = title },
    ) {
        // below the status bar, above the keyboard and the navigation bar; Cancel and Done stay in sight at the bottom while the rest scrolls (the keyboard and three styles are tall)
        Column(Modifier.fillMaxWidth().statusBarsPadding().imePadding().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.outline).clearAndSetSemantics { })
            }
            PadHeader(title, controller.target.label, onClose = controller::cancel)
            PadTabs(model)
            when (model.mode) {
                PadMode.Draw -> DrawPane(model)
                PadMode.Type -> TypePane(model)
            }
            // the inline note (F-51, F-55): a picture of a signature, not a certificate signature
            Row(Modifier.fillMaxWidth().testTag(SignTags.PICTURE_NOTE), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.padding(top = 2.dp).size(18.dp)) { infoMark(colors.muted) }
                Text(stringResource(R.string.pad_picture_note), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
            }
            if (!pad.forSettings) {
                val label = stringResource(if (model.kind == SignatureKind.Initials) R.string.pad_save_initials else R.string.pad_save_signature)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = model.saveForNextTime, role = Role.Checkbox, onValueChange = { model.saveForNextTime = it })
                        .semantics { contentDescription = label }
                        .testTag(SignTags.SAVE_BOX),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(if (model.saveForNextTime) colors.accent else Color.Transparent).border(2.dp, if (model.saveForNextTime) colors.accent else colors.outline, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center,
                    ) { if (model.saveForNextTime) Canvas(Modifier.size(16.dp)) { tick(colors.onAccent) } }
                    Text(label, color = colors.text, fontSize = 16.sp, modifier = Modifier.clearAndSetSemantics { })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PadButton(stringResource(R.string.pad_cancel), primary = false, enabled = true, tag = SignTags.CANCEL, modifier = Modifier.weight(1f), onClick = controller::cancel)
            PadButton(
                stringResource(if (pad.forSettings) R.string.pad_save_in_settings else R.string.pad_done), primary = true, enabled = model.canFinish, tag = SignTags.DONE,
                modifier = Modifier.weight(1f),
            ) { controller.done(pad) }
        }
        }
    }
}

@Composable
private fun PadHeader(title: String, forLabel: String?, onClose: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            if (forLabel != null) Text(stringResource(R.string.pad_for, forLabel), color = colors.muted, fontSize = 14.sp)
        }
        val closeLabel = stringResource(R.string.pad_close)
        Box(
            Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = closeLabel }.testTag(SignTags.PAD_CLOSE),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(20.dp)) { cross(colors.text) } }
    }
}

@Composable
private fun PadTabs(model: SigningPadModel) {
    val colors = FoldmarkTheme.colors
    val label = stringResource(R.string.pad_tabs)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.field).padding(4.dp).selectableGroup().semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((mode, text, tag) in listOf(Triple(PadMode.Draw, R.string.pad_tab_draw, SignTags.TAB_DRAW), Triple(PadMode.Type, R.string.pad_tab_type, SignTags.TAB_TYPE))) {
            val selected = model.mode == mode
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (selected) colors.bar else Color.Transparent)
                    .selectable(selected = selected, role = Role.Tab, onClick = { model.switchTo(mode) })
                    .testTag(tag),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(text), color = colors.text, fontSize = 16.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) }
        }
    }
}

@Composable
private fun DrawPane(model: SigningPadModel) {
    val colors = FoldmarkTheme.colors
    val count = model.strokes.size + if (model.current.isNotEmpty()) 1 else 0
    val described = if (count == 0) stringResource(R.string.pad_describe_empty) else pluralStringResource(R.plurals.pad_describe_strokes, count, count)
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(SignatureArt.Drawn.PAD_WIDTH / SignatureArt.Drawn.PAD_HEIGHT)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(16.dp))
            .background(colors.page)
            .semantics { contentDescription = described }
            .testTag(SignTags.CANVAS)
            .pointerInput(model) {
                // a finger or a stylus: a touch down starts a stroke, moves extend it, lifting ends it; the pad's own units are 1000 by 400
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val toX = SignatureArt.Drawn.PAD_WIDTH / size.width
                    val toY = SignatureArt.Drawn.PAD_HEIGHT / size.height
                    model.beginStroke(down.position.x * toX, down.position.y * toY)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        model.extendStroke(change.position.x * toX, change.position.y * toY)
                        change.consume()
                    }
                    model.endStroke()
                }
            },
    ) {
        Canvas(Modifier.matchParentSize()) {
            baseline(colors.outline, colors.muted)
            drawStrokes((model.strokes + listOf(model.current)).filter { it.isNotEmpty() }.map { s -> s.map { Offset(it.x, it.y) } }, colors.text, fit = false)
        }
        if (!model.hasDrawing) {
            Text(stringResource(R.string.pad_sign_here), color = colors.muted, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).clearAndSetSemantics { })
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val undo = stringResource(R.string.pad_undo_stroke)
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .then(if (model.hasDrawing) Modifier.clickable(role = Role.Button, onClick = model::undoStroke) else Modifier.semantics { disabled() })
                .alpha(if (model.hasDrawing) 1f else 0.4f)
                .semantics { contentDescription = undo }
                .testTag(SignTags.UNDO),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(24.dp)) { undoArrow(colors.muted) } }
        val clear = stringResource(R.string.pad_clear)
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .then(if (model.hasDrawing) Modifier.clickable(role = Role.Button, onClick = model::clear) else Modifier.semantics { disabled() })
                .alpha(if (model.hasDrawing) 1f else 0.4f)
                .testTag(SignTags.CLEAR),
            contentAlignment = Alignment.Center,
        ) { Text(clear, color = colors.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp)) }
    }
}

@Composable
private fun TypePane(model: SigningPadModel) {
    val colors = FoldmarkTheme.colors
    val analysis = model.typed
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val label = stringResource(if (model.kind == SignatureKind.Initials) R.string.pad_type_label_initials else R.string.pad_type_label)
    Text(label, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { })
    val across = rememberKeyboardAcrossTurns() // K10: a turn or a fold gives the keyboard back
    val (name, onName) = rememberFieldValue(model.name)
    HeldKeyboard(across) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                onName(it)
                if (it.text != model.name) model.typeName(it.text)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            // the keyboard's own Done key puts the keyboard away, so Done and Cancel below are in sight
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { keyboard?.hide() }),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outline, focusedContainerColor = colors.field, unfocusedContainerColor = colors.field,
                focusedTextColor = colors.text, unfocusedTextColor = colors.text, cursorColor = colors.accent,
            ),
            modifier = Modifier.fillMaxWidth().then(across.modifier).semantics { contentDescription = label }.testTag(SignTags.NAME),
        )
    }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (offer in analysis.offers) StyleCard(model, analysis, offer)
    }
    if (analysis.unknown.isNotEmpty()) {
        val letters = analysis.unknown.joinToString(" ") { "“$it”" }.let { quoted -> if (analysis.unknown.size == 1) quoted else analysis.unknown.dropLast(1).joinToString(", ") { "“$it”" } + " or “${analysis.unknown.last()}”" }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.warnBg).padding(12.dp).testTag(SignTags.NOTE_NO_FONT),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Canvas(Modifier.padding(top = 2.dp).size(18.dp)) { warnMark(colors.warnText) }
                Text(stringResource(R.string.pad_note_no_font, letters), color = colors.warnText, fontSize = 15.sp, lineHeight = 21.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val remove = stringResource(R.string.pad_remove_letters, analysis.unknown.joinToString("") )
                TextButton(onClick = model::removeUnknownLetters, modifier = Modifier.heightIn(min = 48.dp).testTag(SignTags.REMOVE_LETTERS)) { Text(remove, color = colors.warnText, fontWeight = FontWeight.Bold) }
                TextButton(onClick = { model.switchTo(PadMode.Draw) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SignTags.DRAW_INSTEAD)) {
                    Text(stringResource(R.string.pad_draw_instead), color = colors.warnText, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else if (analysis.noStyleHasEveryLetter) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.field).padding(12.dp).testTag(SignTags.NOTE_NO_STYLE),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top,
        ) {
            Canvas(Modifier.padding(top = 2.dp).size(18.dp)) { warnMark(colors.muted) }
            Text(stringResource(R.string.pad_note_no_style), color = colors.text, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun StyleCard(model: SigningPadModel, analysis: TypedAnalysis, offer: StyleOffer) {
    val colors = FoldmarkTheme.colors
    val selected = offer.style == analysis.selected
    val styleName = stringResource(styleNameRes(offer.style))
    val reason = if (offer.available || !analysis.hasName) null else stringResource(R.string.pad_style_lacks, offer.missing.joinToString(", "))
    val spoken = stringResource(R.string.pad_style_spoken, styleName, analysis.name.ifBlank { stringResource(R.string.pad_sample_name) })
    val unavailable = !offer.selectable
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (unavailable) colors.field else colors.page)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.outline, RoundedCornerShape(16.dp))
            .alpha(if (unavailable) 0.7f else 1f)
            .then(if (unavailable) Modifier else Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = { model.chooseStyle(offer.style) }))
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                if (reason != null) stateDescription = reason
                if (unavailable) disabled()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(SignTags.style(offer.style)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val shown = analysis.name.ifBlank { stringResource(R.string.pad_sample_name) }
        val fallback = if (selected) analysis.fallbackLetters else if (analysis.noStyleHasEveryLetter) offer.missing.filter { m -> TypedSignature.isFallbackScript(m.codePointAt(0)) } else emptyList()
        Text(typedText(shown, offer.style, fallback, 28.sp), color = if (analysis.hasName) colors.text else colors.muted, maxLines = 1)
        if (reason != null) Text(reason, color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp).testTag(SignTags.styleReason(offer.style)))
    }
}

private fun styleNameRes(style: TypeStyle): Int = when (style) {
    TypeStyle.DancingScript -> R.string.pad_style_dancing_script
    TypeStyle.Caveat -> R.string.pad_style_caveat
    TypeStyle.HomemadeApple -> R.string.pad_style_homemade_apple
}

@Composable
private fun PadButton(text: String, primary: Boolean, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (primary) (if (enabled) colors.accent else colors.accent.copy(alpha = 0.35f)) else Color.Transparent)
            .then(if (primary) Modifier else Modifier.border(1.dp, colors.outline, RoundedCornerShape(26.dp)))
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { disabled() })
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (primary) colors.onAccent else colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
}

// ---------------------------------------------------------------- SH-08

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignaturePickerSheet(controller: SigningController, onManage: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.picker_title)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = controller::cancel,
        sheetState = sheetState,
        containerColor = colors.bar,
        contentColor = colors.text,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        modifier = Modifier.testTag(SignTags.PICKER).semantics { paneTitle = title },
    ) {
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.outline).clearAndSetSemantics { })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    controller.target.label?.let { Text(stringResource(R.string.picker_fits, it), color = colors.muted, fontSize = 14.sp) }
                }
                val closeLabel = stringResource(R.string.picker_close)
                Box(
                    Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = controller::cancel).semantics { contentDescription = closeLabel }.testTag(SignTags.PICKER_CLOSE),
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(20.dp)) { cross(colors.text) } }
            }
            for (saved in controller.saved) SavedRow(saved) { controller.pick(saved) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PadButton(stringResource(R.string.picker_manage), primary = false, enabled = true, tag = SignTags.PICKER_MANAGE, modifier = Modifier.weight(1f)) {
                    controller.cancel()
                    onManage()
                }
                PadButton(stringResource(R.string.picker_new), primary = true, enabled = true, tag = SignTags.PICKER_NEW, modifier = Modifier.weight(1f), onClick = controller::newSignature)
            }
            Text(stringResource(R.string.picker_private), color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag(SignTags.PICKER_PRIVATE))
        }
    }
}

/** What a saved signature is called: "Drawn signature", "Typed signature" or "Initials". */
@Composable
internal fun savedTitle(saved: SavedSignature): String = stringResource(
    when {
        saved.kind == SignatureKind.Initials -> R.string.picker_initials
        saved.art is SignatureArt.Drawn -> R.string.picker_drawn
        else -> R.string.picker_typed
    },
)

@Composable
private fun SavedRow(saved: SavedSignature, onPick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val title = savedTitle(saved)
    val added = stringResource(R.string.picker_added, remember(saved.addedMillis) { DateUtils.formatDateTime(null, saved.addedMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR) })
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onPick)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $added" }
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(SignTags.saved(saved.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SignatureThumb(saved.art, colors.text, Modifier.size(width = 140.dp, height = 56.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(added, color = colors.muted, fontSize = 14.sp)
        }
    }
}

// ---------------------------------------------------------------- D-16 and the notice

/** D-16 "About drawn signatures": shown once, the first time anyone signs (F-51, F-55, Q-18). OK and Learn more both mark it seen. */
@Composable
fun AboutDrawnSignaturesDialog(controller: SigningController) {
    val colors = FoldmarkTheme.colors
    AlertDialog(
        onDismissRequest = { controller.dismissAboutDrawn(learnMore = false) }, // Back or a tap outside is OK: the note has been shown
        icon = { Canvas(Modifier.size(28.dp)) { infoMark(colors.accent) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.d16_title), color = colors.text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() }.testTag(SignTags.ABOUT_TITLE))
                Text(stringResource(R.string.d16_body), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.testTag(SignTags.ABOUT_BODY))
            }
        },
        dismissButton = { TextButton(onClick = { controller.dismissAboutDrawn(learnMore = true) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SignTags.ABOUT_LEARN_MORE)) { Text(stringResource(R.string.d16_learn_more)) } },
        confirmButton = { TextButton(onClick = { controller.dismissAboutDrawn(learnMore = false) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SignTags.ABOUT_OK)) { Text(stringResource(R.string.d16_ok), fontWeight = FontWeight.Bold) } },
        containerColor = colors.bar,
        modifier = Modifier.testTag(SignTags.ABOUT),
    )
}

/** The short message after signing (F-51: "if saving one fails, it is still placed, and the user is told"). A bar over the page, with OK. */
@Composable
fun SignNoticeBar(notice: SignNotice, onOk: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val text = stringResource(
        when (notice) {
            SignNotice.NotKept -> R.string.notice_not_kept
            SignNotice.StoreFull -> R.string.notice_store_full
            SignNotice.CannotPlaceYet -> R.string.notice_cannot_place
            SignNotice.PlaceFailed -> R.string.notice_place_failed
        },
    )
    Box(modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.chip).padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 8.dp).testTag(SignTags.NOTICE),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = colors.onChip, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { paneTitle = text })
            TextButton(onClick = onOk, modifier = Modifier.heightIn(min = 48.dp).testTag(SignTags.NOTICE_OK)) { Text(stringResource(R.string.notice_ok), color = colors.onChip, fontWeight = FontWeight.Bold) }
        }
    }
}

// ---------------------------------------------------------------- drawing helpers

private fun DrawScope.baseline(line: Color, mark: Color) {
    val y = size.height * 0.74f
    val left = size.width * 0.05f
    drawLine(line, Offset(left, y), Offset(size.width - left, y), strokeWidth = 1.5f * density)
    val m = 6f * density
    val x = left + m
    drawLine(mark, Offset(x - m / 2, y - m * 1.4f - m / 2), Offset(x + m / 2, y - m * 1.4f + m / 2), strokeWidth = 1.5f * density, cap = StrokeCap.Round)
    drawLine(mark, Offset(x + m / 2, y - m * 1.4f - m / 2), Offset(x - m / 2, y - m * 1.4f + m / 2), strokeWidth = 1.5f * density, cap = StrokeCap.Round)
}

private fun DrawScope.cross(color: Color) {
    val stroke = size.minDimension / 9f
    drawLine(color, Offset(size.width * 0.2f, size.height * 0.2f), Offset(size.width * 0.8f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.8f, size.height * 0.2f), Offset(size.width * 0.2f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
}

private fun DrawScope.tick(color: Color) {
    val stroke = size.minDimension / 6f
    drawLine(color, Offset(size.width * 0.15f, size.height * 0.55f), Offset(size.width * 0.4f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.4f, size.height * 0.8f), Offset(size.width * 0.88f, size.height * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
}

private fun DrawScope.infoMark(color: Color) {
    val stroke = size.minDimension / 12f
    drawCircle(color, radius = size.minDimension / 2f - stroke, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
    drawLine(color, Offset(size.width / 2f, size.height * 0.45f), Offset(size.width / 2f, size.height * 0.72f), strokeWidth = stroke * 1.3f, cap = StrokeCap.Round)
    drawCircle(color, radius = stroke * 0.9f, center = Offset(size.width / 2f, size.height * 0.29f))
}

private fun DrawScope.warnMark(color: Color) {
    val stroke = size.minDimension / 12f
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width / 2f, size.height * 0.1f)
        lineTo(size.width * 0.95f, size.height * 0.9f)
        lineTo(size.width * 0.05f, size.height * 0.9f)
        close()
    }
    drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    drawLine(color, Offset(size.width / 2f, size.height * 0.4f), Offset(size.width / 2f, size.height * 0.62f), strokeWidth = stroke * 1.2f, cap = StrokeCap.Round)
    drawCircle(color, radius = stroke * 0.8f, center = Offset(size.width / 2f, size.height * 0.76f))
}

private fun DrawScope.undoArrow(color: Color) {
    val stroke = size.minDimension / 11f
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.3f, size.height * 0.25f)
        lineTo(size.width * 0.12f, size.height * 0.42f)
        lineTo(size.width * 0.3f, size.height * 0.59f)
        moveTo(size.width * 0.14f, size.height * 0.42f)
        lineTo(size.width * 0.62f, size.height * 0.42f)
        cubicTo(size.width * 0.9f, size.height * 0.42f, size.width * 0.9f, size.height * 0.82f, size.width * 0.62f, size.height * 0.82f)
        lineTo(size.width * 0.35f, size.height * 0.82f)
    }
    drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}
