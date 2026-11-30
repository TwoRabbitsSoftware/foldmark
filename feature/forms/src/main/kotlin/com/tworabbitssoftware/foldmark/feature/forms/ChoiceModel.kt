// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields

/**
 * What the choice list (SH-10) shows and what a tap on a row does, apart from how it is drawn. Pure, so it is tested without a phone.
 *
 * A field of one choice (a drop-down, a list that takes one) shows radio rows, and a tap picks that row; a list that takes several shows check rows, and a tap switches that row on or off.
 */
object ChoiceModel {
    /** The rows are check rows (several choices) and not radio rows (one). */
    fun takesSeveral(field: FormField): Boolean = field.kind == FormFieldKind.List && field.multiSelect

    /** The values chosen now. */
    fun chosen(field: FormField): Set<String> = FormFields.chosen(field.value).toSet()

    /** Whether the row of [value] is selected. A text typed into an editable drop-down that is not one of the options selects no row. */
    fun isSelected(field: FormField, value: String): Boolean = value in chosen(field)

    /**
     * The value the field gets when the row of [value] is tapped: for one choice, [value] (a second tap on the chosen row keeps it: a drop-down is not a switch); for several, the chosen values with
     * [value] added or taken away, **in the order of the options** (so the same set is always the same text, and undo compares equal).
     */
    fun afterTap(field: FormField, value: String): String {
        if (!takesSeveral(field)) return value
        val now = chosen(field)
        val next = if (value in now) now - value else now + value
        return FormFields.join(field.options.map { it.value }.filter { it in next })
    }

    /** What the sheet says under its title: "choose one" or "choose any" (SH-10). */
    fun hintKind(field: FormField): ChoiceHint = if (takesSeveral(field)) ChoiceHint.Any else ChoiceHint.One

    /** Whether the sheet has the "Or type your own" row: an editable drop-down. */
    fun canTypeOwn(field: FormField): Boolean = field.kind == FormFieldKind.DropDown && field.editable

    /** Whether the sheet closes by itself when a row is tapped: a choice of one is done, a choice of several is not (the person ticks more, then taps Done). */
    fun closesOnTap(field: FormField): Boolean = !takesSeveral(field)
}

enum class ChoiceHint { One, Any }
