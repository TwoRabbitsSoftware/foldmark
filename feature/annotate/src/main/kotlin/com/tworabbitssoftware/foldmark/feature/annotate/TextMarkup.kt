// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SelectionAction
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyles
import com.tworabbitssoftware.foldmark.core.session.DocumentSession

/**
 * **The one markup operation** (F-40, WO-18): the text markup of the tools (a drag with Highlight, Underline, Strike-out or Squiggly) and of SH-07's rows (the same four marks on the selected text)
 * both come here, so they make the same annotation in the same colour. One [EditOp.AddMarkup] per page the text touches, each with a new id, given to the session, which journals it.
 */
object TextMarkup {
    /** The tool whose colour a mark of [kind] takes: the tool of the same name (F-44 keeps one style per tool). */
    fun toolOf(kind: MarkupKind): ToolKind = when (kind) {
        MarkupKind.Highlight -> ToolKind.Highlight
        MarkupKind.Underline -> ToolKind.Underline
        MarkupKind.StrikeOut -> ToolKind.StrikeOut
        MarkupKind.Squiggly -> ToolKind.Squiggly
    }

    /**
     * Marks the shapes of each page in [parts] (page, shapes of its lines) with [kind] in the style of its tool: the colour, and for the highlighter the opacity (the other three are opaque).
     * Returns the ids made, in page order. A page with no shapes is skipped. Throws what [DocumentSession.perform] throws (an [java.io.IOException], a read-only document).
     */
    suspend fun add(session: DocumentSession, styles: ToolStyles, kind: MarkupKind, parts: List<Pair<Int, List<Quad>>>): List<AnnotationId> {
        val style = styles.styleOf(toolOf(kind))
        val opacity = if (kind == MarkupKind.Highlight) style.opacity else 1f
        val made = ArrayList<AnnotationId>()
        for ((page, quads) in parts) {
            if (quads.isEmpty()) continue
            val id = AnnotationId.newId()
            session.perform(EditOp.AddMarkup(page, kind, quads, style.colorArgb, opacity, id))
            made += id
        }
        return made
    }
}

/** The words of SH-07's three rows this module contributes, from the app's strings (this module has no screen of its own). */
class MarkupRowLabels(val underline: String, val strikeOut: String, val squiggly: String, val readOnlyReason: String, val restrictedReason: String = "")

/**
 * **SH-07's Underline, Strike-out and Squiggly rows** (04, SH-07; WO-16 left them to WO-18): [SelectionAction]s that mark the selected text through [TextMarkup], with no annotate mode needed.
 * Highlight is WO-16's own row. They are disabled, with the reason, while the document is read-only. `:app` adds them to the selection menu's rows.
 */
fun markupSelectionActions(
    session: DocumentSession,
    styles: ToolStyles,
    labels: MarkupRowLabels,
    readOnly: Boolean,
    onFailed: () -> Unit = {},
    /** The author forbids annotating (F-04): the rows are unavailable, with the author's reason. */
    annotateRestricted: Boolean = false,
    /** The engine has not yet said what the author allows: the rows are unavailable, with no reason (fail closed). */
    annotateUnknown: Boolean = false,
): List<SelectionAction> {
    fun row(id: SelectionActionId, label: String, kind: MarkupKind) = SelectionAction(
        id, label, label, enabled = !readOnly && !annotateRestricted && !annotateUnknown,
        disabledReason = when {
            readOnly -> labels.readOnlyReason
            annotateRestricted -> labels.restrictedReason.ifEmpty { null }
            else -> null
        },
    ) { text ->
        try {
            TextMarkup.add(session, styles, kind, text.parts.map { it.page to it.quads })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: java.io.IOException) {
            onFailed()
        } catch (_: IllegalStateException) {
            onFailed()
        }
    }
    return listOf(
        row(SelectionActionId.Underline, labels.underline, MarkupKind.Underline),
        row(SelectionActionId.StrikeOut, labels.strikeOut, MarkupKind.StrikeOut),
        row(SelectionActionId.Squiggly, labels.squiggly, MarkupKind.Squiggly),
    )
}


/** The words of SH-07's three rows, from this module's own strings. */
fun markupRowLabels(context: android.content.Context): MarkupRowLabels = MarkupRowLabels(
    underline = context.getString(R.string.selection_underline),
    strikeOut = context.getString(R.string.selection_strike_out),
    squiggly = context.getString(R.string.selection_squiggly),
    readOnlyReason = context.getString(R.string.selection_markup_read_only_reason),
    restrictedReason = context.getString(R.string.selection_markup_restricted_reason),
)
