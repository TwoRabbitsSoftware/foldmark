// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * **Interactive forms** (F-50, WO-21): the model of a page's fields that the engine reports and the form bar and SH-10 show. **Added by WO-21; additions only.**
 *
 * A field is named by its **fully qualified PDF field name** ([FormFieldId]): it is the same after a reload, a repair or a replay of the journal (an object number may change), which is what the edit
 * journal needs. A field with no name gets `obj-<number>` of its widget. Several widgets can belong to one field (the buttons of a radio group, a field shown twice): the field is **one** entry
 * and lists its [FormField.widgets].
 */
@JvmInline
value class FormFieldId(val value: String) {
    init {
        require(value.isNotEmpty()) { "A field has a name" }
    }

    override fun toString() = value
}

/** The kinds of field a person can fill (F-50). Push buttons, signature fields and unknown kinds are not listed: they are not filled here (a signature field is WO-22 and WO-23). */
enum class FormFieldKind { Text, CheckBox, Radio, DropDown, List }

/** One choice of a drop-down or a list: the [value] that is stored in the field and the [label] that is shown (the same when the file gives no separate label). */
data class FieldOption(val value: String, val label: String)

/**
 * One widget (the box on the page) of a field: where it is on [FormField.page] in [rect] and, for a **check box** its "on" state and for a **radio button** its own export value ([value], else empty).
 * Selecting a radio group's option means setting the field to that button's [value].
 */
data class FieldWidget(val rect: PageRect, val value: String = "")

/**
 * A fillable field of a page, as the engine reads it now.
 *
 * **[value] by kind:** text: the text; check box: the "on" state's name when checked (usually `Yes` or `On`), else [FormFields.OFF]; radio group: the export value of the selected button, else
 * [FormFields.OFF]; drop-down: the chosen option's value (or the field's own text when [editable]); list: the chosen options' values joined by [FormFields.SEPARATOR] (use [FormFields.chosen] and
 * [FormFields.join]).
 *
 * @property maxLength the most characters a text field holds, 0 for no limit (F-50: the limit is respected and the person is told why).
 * @property readOnly the file says the field cannot be changed: it is not offered for filling and Next and Previous pass it.
 * @property editable a drop-down that also takes a value of the person's own ("Or type your own" in SH-10).
 * @property label the name the person reads: the field's tooltip text when the file has one, else its name.
 */
data class FormField(
    val id: FormFieldId,
    val page: Int,
    val kind: FormFieldKind,
    val label: String,
    val widgets: List<FieldWidget>,
    val value: String,
    val options: List<FieldOption> = emptyList(),
    val maxLength: Int = 0,
    val multiline: Boolean = false,
    val password: Boolean = false,
    val readOnly: Boolean = false,
    val required: Boolean = false,
    val multiSelect: Boolean = false,
    val editable: Boolean = false,
) {
    /** The smallest rectangle that holds every widget of the field (where to scroll to). */
    val rect: PageRect
        get() = PageRect(widgets.minOf { it.rect.left }, widgets.minOf { it.rect.top }, widgets.maxOf { it.rect.right }, widgets.maxOf { it.rect.bottom })

    /** True when the field holds something: text that is not empty, a checked box, a selected radio button, a chosen option. */
    val filled: Boolean get() = FormFields.isFilled(kind, value)
}

/** How a file's XFA is shown by MuPDF (F-50): none, **hybrid** (it also has an AcroForm: fillable) or **pure** (no usable AcroForm: a placeholder page; it cannot be filled). */
enum class XfaKind { None, Hybrid, Pure }

/**
 * What a document says about its forms: whether it has an AcroForm and its XFA kind. Scripts in forms are never run, whatever the file says (check M9). [hasScripts] is true when the file carries scripts
 * (an open action, document actions, named scripts, or a calculation order): they are not run, so the app says so once (F-50).
 */
data class FormInfo(val hasAcroForm: Boolean, val xfa: XfaKind, val hasScripts: Boolean = false) {
    companion object {
        val NONE = FormInfo(hasAcroForm = false, xfa = XfaKind.None)
    }
}

/** The values of fields, and the rules that do not need the engine. */
object FormFields {
    /** The value of a check box that is not checked and of a radio group with nothing selected. */
    const val OFF = "Off"

    /** Joins the chosen values of a multi-select list into one [FormField.value] (a character no option holds). */
    const val SEPARATOR = '\u001F'

    fun join(values: List<String>): String = values.joinToString(SEPARATOR.toString())

    fun chosen(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(SEPARATOR)

    fun isFilled(kind: FormFieldKind, value: String): Boolean = when (kind) {
        FormFieldKind.Text -> value.isNotEmpty()
        FormFieldKind.CheckBox, FormFieldKind.Radio -> value.isNotEmpty() && value != OFF
        FormFieldKind.DropDown, FormFieldKind.List -> value.isNotEmpty()
    }

    /** F-50's wording when a text field is full (the design's wording, shown as a short message). */
    fun fullMessage(maxLength: Int): String = "This field is full: it holds up to $maxLength characters."

    /**
     * What a text field keeps of what was typed (F-50: "when 7 are typed, then 5 are kept and the user is told why"): the text cut to [maxLength] characters (0: no limit), and whether it was cut.
     * It never cuts in the middle of a letter that takes two UTF-16 units. A line break is kept only in a [multiline] field.
     */
    fun fit(typed: String, maxLength: Int, multiline: Boolean = false): Fitted {
        val text = if (multiline) typed else typed.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        if (maxLength <= 0 || text.codePointCount(0, text.length) <= maxLength) return Fitted(text, cut = false)
        val end = text.offsetByCodePoints(0, maxLength)
        return Fitted(text.substring(0, end), cut = true)
    }

    /** The result of [fit]: what is kept and whether letters were left out. */
    data class Fitted(val text: String, val cut: Boolean)
}
