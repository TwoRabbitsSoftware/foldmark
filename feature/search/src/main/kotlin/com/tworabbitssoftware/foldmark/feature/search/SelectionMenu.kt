// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SelectedText
import com.tworabbitssoftware.foldmark.core.model.SelectionAction
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/** Test tags of SH-07 and D-12. */
object SelectionTags {
    const val MENU = "selection-menu"
    const val FAILURE = "selection-failure"
    const val DIALOG_OK = "selection-dialog-ok"
    const val DIALOG = "selection-dialog"
    fun action(id: SelectionActionId) = "selection-action-${id.name}"
}

private fun iconOf(id: SelectionActionId): DrawScope.(androidx.compose.ui.graphics.Color) -> Unit = when (id) {
    SelectionActionId.Copy -> { c -> copy(c) }
    SelectionActionId.Highlight -> { c -> highlighter(c) }
    SelectionActionId.Underline -> { c -> underline(c) }
    SelectionActionId.StrikeOut -> { c -> strikeOut(c) }
    SelectionActionId.Squiggly -> { c -> squiggly(c) }
    SelectionActionId.SearchForThis -> { c -> magnifier(c) }
    SelectionActionId.LookUp -> { c -> lookUp(c) }
    SelectionActionId.ShareText -> { c -> share(c) }
    SelectionActionId.SelectAllOnPage -> { c -> selectAll(c) }
    SelectionActionId.ChangeMark -> { c -> highlighter(c) } // F-43: the mark under the word (its kind is the reader's most common mark, a highlight)
}

/**
 * SH-07, the menu of the text selection (04, F-31): the rows of the [actions] it is given, in the fixed order of [SelectionActionId], three to a row, on a dark card **docked to the top or the bottom edge**
 * of the viewer (the edge away from the selection, [SelectionController.menuAtBottom]; the page overlay gives no position of the selection in the window, so the card is not placed beside it). A row nobody
 * contributed is not shown (Underline, Strike-out and Squiggly are WO-18's). **A row that is unavailable is drawn dimmed and says so to a screen reader; a tap on it opens D-12** with the action's name and
 * the reason (the author restricted copying: "Reading and search still work").
 *
 * An action runs with what is selected; afterwards the selection goes and the menu with it ([SelectionActionId.SelectAllOnPage] keeps it, with the new selection).
 *
 * With [maxHeight] the card is no higher than that and its rows scroll (a page strip too short for the whole card, [MenuPlacement.Compact]), with a scroll mark at its end edge that stays: the cut can fall
 * between two rows, and the card would then look complete. [onFullHeight] is told the card's height with all its rows, in pixels, whatever it is cut to: the place is chosen by that.
 * [onOneRowHeight] is told the height of a card that shows its first row alone, in pixels (the row is as tall as its tallest cell): a row is taller at a large text size, and a card is never cut shorter
 * than that.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SelectionMenu(
    controller: SelectionController,
    actions: List<SelectionAction>,
    modifier: Modifier = Modifier,
    maxHeight: Dp? = null,
    onFullHeight: (Int) -> Unit = {},
    onOneRowHeight: (Int) -> Unit = {},
) {
    if (!controller.active) return
    val colors = FoldmarkTheme.colors
    val scope = rememberCoroutineScope()
    val ordered = SelectionActionId.entries.mapNotNull { id -> actions.firstOrNull { it.id == id } }
    val label = stringResource(R.string.selection_menu)
    val edges = with(LocalDensity.current) { (CARD_PADDING * 2).roundToPx() }
    Column(
        modifier
            .widthIn(max = 380.dp)
            .then(if (maxHeight != null) Modifier.heightIn(max = maxHeight) else Modifier)
            .background(colors.chip, RoundedCornerShape(20.dp))
            .padding(CARD_PADDING)
            .semantics { contentDescription = label }
            .testTag(SelectionTags.MENU),
    ) {
        val scroll = rememberScrollState()
        Column((if (maxHeight != null) Modifier.scrollMark(scroll, colors.onChip).verticalScroll(scroll) else Modifier).onSizeChanged { onFullHeight(it.height + edges) }) {
            // the cells wrap onto as many lines as the width needs, so a long label ("Select all on page") is never squeezed into a third of the card
            // where each cell stands and how tall it is: the first row is the cells that share the first cell's top
            val cells = remember(ordered.size) { HashMap<Int, Pair<Float, Int>>() }
            FlowRow {
                ordered.forEachIndexed { index, action ->
                    val measured = Modifier.onPlaced { placed ->
                        cells[index] = placed.positionInParent().y to placed.size.height
                        val top = cells[0]?.first ?: return@onPlaced
                        onOneRowHeight(cells.values.filter { it.first == top }.maxOf { it.second } + edges)
                    }
                    ActionCell(action, measured) {
                        HandleLog.line("menu: the action ${action.id} was tapped (a touch that lands on the card is the card's, not a handle's)")
                        if (!action.enabled) {
                            controller.restrictedAction = action
                        } else {
                            val selected = controller.selected ?: return@ActionCell
                            controller.failure = null
                            scope.launch {
                                action.action(selected)
                                // the selection goes with the action, unless the action says it could not do it (the menu then says so and stays), or it made a new selection (Select all on page), or it only opened SH-13 (Look
                                // up: the words go, and the selection with them, when an app is picked there; Back keeps it, F-35)
                                if (action.id != SelectionActionId.SelectAllOnPage && action.id != SelectionActionId.LookUp && controller.failure == null) controller.clear()
                            }
                        }
                    }
                }
            }
            controller.failure?.let { failure ->
                Text(failure, color = colors.onChip, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag(SelectionTags.FAILURE))
            }
        }
    }
    controller.restrictedAction?.let { RestrictedDialog(it) { controller.restrictedAction = null } }
}

/** A thin bar in the card's margin, at its end edge: how much of the rows is in view and where. Drawn only while there is something to scroll to. */
private fun Modifier.scrollMark(scroll: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val hidden = scroll.maxValue
    if (hidden <= 0 || hidden == Int.MAX_VALUE) return@drawWithContent
    val all = size.height + hidden
    val width = 3.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Rtl) -width - 2.dp.toPx() else size.width + 2.dp.toPx()
    drawRoundRect(color.copy(alpha = 0.6f), topLeft = Offset(x, size.height * scroll.value / all), size = Size(width, size.height * size.height / all), cornerRadius = CornerRadius(width / 2f))
}

@Composable
private fun ActionCell(action: SelectionAction, modifier: Modifier, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val draw = iconOf(action.id)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .alpha(if (action.enabled) 1f else 0.45f)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics {
                contentDescription = action.spokenName
                if (!action.enabled) {
                    disabled()
                    stateDescription = action.disabledReason.orEmpty()
                }
            }
            .testTag(SelectionTags.action(action.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.size(22.dp)) { draw(colors.onChip) }
        Text(action.label, color = colors.onChip, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** D-12, Restricted by author (04): which action, and why it is unavailable; one button, OK. */
@Composable
private fun RestrictedDialog(action: SelectionAction, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.selection_unavailable_title, action.label)) },
        text = { Text(action.disabledReason.orEmpty()) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag(SelectionTags.DIALOG_OK)) { Text(stringResource(R.string.restricted_ok)) } },
        modifier = Modifier.testTag(SelectionTags.DIALOG),
    )
}

/**
 * The rows WO-16 itself contributes to SH-07 (F-31): **Copy** (the plain text of the selection, on the clipboard exactly as selected; unavailable with the reason when the author restricted copying,
 * while search stays allowed), **Highlight** (the existing highlight operation, on each page of the selection; unavailable on a read-only file), **Search for this**, **Share text** (also unavailable with the reason when copying is restricted: it sends the same text out) and **Select all on
 * page**. Other modules add theirs to the list the menu is given (WO-18's markups, later the other apps' text actions) without editing this module.
 */
fun standardSelectionActions(
    context: Context,
    scope: CoroutineScope,
    session: DocumentSession,
    selection: SelectionController,
    search: SearchController,
    highlight: HighlightTool?,
    readOnly: Boolean,
    /** The author forbids annotating (F-04): Highlight is unavailable, with the author's reason. */
    annotateRestricted: Boolean = false,
    /** The engine has not yet said what the author allows: Highlight is unavailable, with no reason (it fails closed). */
    annotateUnknown: Boolean = false,
): List<SelectionAction> {
    val copyLabel = context.getString(R.string.selection_copy)
    val rows = ArrayList<SelectionAction>()
    rows += SelectionAction(
        SelectionActionId.Copy, copyLabel, copyLabel, enabled = selection.copyAllowed == true,
        disabledReason = if (selection.copyAllowed == false) context.getString(R.string.restricted_copy_body) else null, // null (not asked, or the engine failed): unavailable with no reason
    ) { text -> copyToClipboard(context, text.text) }
    if (highlight != null) {
        val label = context.getString(R.string.selection_highlight)
        rows += SelectionAction(
            SelectionActionId.Highlight, label, label, enabled = !readOnly && !annotateRestricted && !annotateUnknown,
            disabledReason = when {
                readOnly -> context.getString(R.string.selection_read_only_reason)
                annotateRestricted -> context.getString(R.string.restricted_annotate_body)
                else -> null
            },
        ) { text ->
            addHighlights(context, session, selection, highlight, text)
        }
    }
    val searchLabel = context.getString(R.string.selection_search_for_this)
    rows += SelectionAction(SelectionActionId.SearchForThis, searchLabel, searchLabel, enabled = true, disabledReason = null) { text ->
        val words = text.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(MAX_SEARCH_WORDS) ?: return@SelectionAction
        search.open(words)
    }
    val shareLabel = context.getString(R.string.selection_share_text)
    // sharing sends the same text to another app, so it follows the author's restriction as Copy does (F-04: the app blocks every restricted action); search for this stays allowed
    rows += SelectionAction(
        SelectionActionId.ShareText, shareLabel, shareLabel, enabled = selection.copyAllowed == true,
        disabledReason = if (selection.copyAllowed == false) context.getString(R.string.restricted_share_body) else null,
    ) { text -> shareText(context, text.text) }
    val allLabel = context.getString(R.string.selection_select_all)
    rows += SelectionAction(SelectionActionId.SelectAllOnPage, allLabel, allLabel, enabled = true, disabledReason = null) { text ->
        text.parts.firstOrNull()?.let { selection.selectAllOnPage(it.page) }
    }
    return rows
}

/** The card's own margin around its rows. */
private val CARD_PADDING = 8.dp

private const val MAX_SEARCH_WORDS = 80

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(null, text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, context.getString(R.string.selection_share_title))
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        // no app takes plain text: nothing to share with
    }
}

/** Highlights each page's part of the selection with the existing operation; the first one that fails stops it and the menu says so (the selection and the menu stay). */
private suspend fun addHighlights(context: Context, session: DocumentSession, selection: SelectionController, highlight: HighlightTool, text: SelectedText) {
    for (part in text.parts) {
        if (part.quads.isEmpty()) continue
        try {
            highlight.highlight(session, TextRange(part.page, part.text, part.quads))
        } catch (_: IOException) {
            selection.failure = context.getString(R.string.selection_highlight_failed)
            return
        } catch (_: IllegalStateException) {
            return // the document closed
        }
    }
}
