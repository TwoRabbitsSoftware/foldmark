// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId

/**
 * Which field comes next (F-50, the form bar). Pure, so it is tested without a phone.
 *
 * **The order** is the document's: page by page, and on a page the order the engine lists the fields in (the page's annotation order, which is the order the author gave). **A read-only field is
 * skipped** (there is nothing to do in it), and so is anything the engine does not list (push buttons, signature fields). The first Previous and the last Next do nothing: the form bar disables them.
 */
object FormNavigation {
    /** What the bar steps through: [fields] (every page's, in page order) without the read-only ones. */
    fun order(fields: List<FormField>): List<FormField> = fields.filter { !it.readOnly }

    /** Where [id] stands in [order] (from 0), or null when it is not in it. */
    fun indexOf(order: List<FormField>, id: FormFieldId): Int? = order.indexOfFirst { it.id == id }.takeIf { it >= 0 }

    /** The field after [id], or null when [id] is the last (or not in [order]). With no field selected yet, the first. */
    fun next(order: List<FormField>, id: FormFieldId?): FormField? {
        if (id == null) return order.firstOrNull()
        val at = indexOf(order, id) ?: return null
        return order.getOrNull(at + 1)
    }

    /** The field before [id], or null when [id] is the first (or not in [order]). With no field selected yet, the last. */
    fun previous(order: List<FormField>, id: FormFieldId?): FormField? {
        if (id == null) return order.lastOrNull()
        val at = indexOf(order, id) ?: return null
        return order.getOrNull(at - 1)
    }

    /**
     * **Fill in** (F-50, cycle 70): the field the hint opens, **the first one not yet filled** in [order] (the first field when all are filled; null when there is none). Pure.
     */
    fun firstToFill(order: List<FormField>): FormField? = order.firstOrNull { !it.filled } ?: order.firstOrNull()

    /** How many of [fields] hold something (S-02: "2 of 6 filled"). A read-only field is not counted, it is not for the person to fill. */
    fun filledCount(fields: List<FormField>): Int = order(fields).count { it.filled }
}
