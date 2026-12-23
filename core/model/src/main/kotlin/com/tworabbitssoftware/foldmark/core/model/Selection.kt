// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * The fixed order of SH-07's rows (04, SH-07 "Shows"). **Added in WO-16 (m3b-search-select); WO-16's own file, under a shared lease.** Underline, Strike-out and Squiggly are WO-18's: until it is merged
 * nobody contributes them and they are not shown (a row nobody contributed is hidden, as in the Document menu).
 */
enum class SelectionActionId { Copy, Highlight, Underline, StrikeOut, Squiggly, SearchForThis, LookUp, ShareText, SelectAllOnPage, ChangeMark }

/** The text of the selection on one page, and the shapes that cover it (one per line), in PDF points from the page's top-left corner as shown: what a markup action works on. */
data class SelectedPart(val page: Int, val text: String, val quads: List<Quad>)

/** What an action of the selection menu is given: the plain text of the whole selection (what Copy puts on the clipboard, exactly) and the part of it on each page, in page order. */
class SelectedText(val text: String, val parts: List<SelectedPart>)

/**
 * One row of SH-07 (the text selection's menu), contributed by the module that owns it, like [DocumentMenuRow]: the menu only draws the rows it is given, in the fixed order of [SelectionActionId], and hides
 * a row nobody contributed. So another module (WO-18's markups, later the other apps' text actions) adds an action without editing `feature/search`.
 *
 * @property label the visible words of the row.
 * @property spokenName what a screen reader says for the row.
 * @property enabled false when the row cannot be used now (Copy, when the author restricted copying): it is drawn but unavailable, and a tap on it tells why ([disabledReason], D-12).
 * @property disabledReason why the row is unavailable (the author's restriction); null when [enabled].
 * @property action what the row does with the selection; the menu closes after it. It may take its time (an edit): the menu does not wait.
 */
data class SelectionAction(
    val id: SelectionActionId,
    val label: String,
    val spokenName: String,
    val enabled: Boolean,
    val disabledReason: String?,
    val action: suspend (SelectedText) -> Unit,
)
