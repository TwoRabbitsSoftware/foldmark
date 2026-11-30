// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.PageRect

/** The fields of one page as flat arrays, which is what crosses the process boundary (WO-21). [FormMapping.unflatten] reads them back. */
internal class FlatFields(
    val ids: Array<String>,
    val kinds: IntArray,
    val labels: Array<String>,
    val values: Array<String>,
    val flags: IntArray,
    val maxLengths: IntArray,
    val widgetCounts: IntArray,
    val widgetRects: FloatArray,
    val widgetValues: Array<String>,
    val optionCounts: IntArray,
    val optionValues: Array<String>,
    val optionLabels: Array<String>,
)

/** What the engine knows about one field before it is turned into a [FormField] (the MuPDF calls are made apart, so this part is tested without MuPDF). */
internal class RawWidget(val rect: PageRect, val onState: String, val state: String)

/** Pure helpers of the engine's form calls (WO-21, F-50): flat arrays, the names of a field and its choices. Tested without the engine. */
internal object FormMapping {
    const val FLAG_READ_ONLY = 1
    const val FLAG_MULTILINE = 2
    const val FLAG_PASSWORD = 4
    const val FLAG_REQUIRED = 8
    const val FLAG_MULTI_SELECT = 16
    const val FLAG_EDITABLE = 32

    /**
     * What kind of XFA a file has, from three facts of its objects (F-50; MuPDF's own `wasPureXFA` is not used, it crashes on Android 10): 0 none (no XFA), 2 **pure** (XFA and either no fields to fill or
     * `NeedsRendering` true, the dynamic kind whose pages are a "please wait" placeholder), 1 **hybrid** (XFA and fields to fill).
     */
    fun xfaKindOf(hasXfa: Boolean, hasFields: Boolean, needsRendering: Boolean): Int = if (!hasXfa) 0 else if (!hasFields || needsRendering) 2 else 1

    fun flagsOf(f: FormField): Int =
        (if (f.readOnly) FLAG_READ_ONLY else 0) or (if (f.multiline) FLAG_MULTILINE else 0) or (if (f.password) FLAG_PASSWORD else 0) or
            (if (f.required) FLAG_REQUIRED else 0) or (if (f.multiSelect) FLAG_MULTI_SELECT else 0) or (if (f.editable) FLAG_EDITABLE else 0)

    fun flatten(fields: List<FormField>): FlatFields = FlatFields(
        ids = Array(fields.size) { fields[it].id.value },
        kinds = IntArray(fields.size) { fields[it].kind.ordinal },
        labels = Array(fields.size) { fields[it].label },
        values = Array(fields.size) { fields[it].value },
        flags = IntArray(fields.size) { flagsOf(fields[it]) },
        maxLengths = IntArray(fields.size) { fields[it].maxLength },
        widgetCounts = IntArray(fields.size) { fields[it].widgets.size },
        widgetRects = FloatArray(fields.sumOf { it.widgets.size } * 4).also { out ->
            var at = 0
            for (f in fields) for (w in f.widgets) {
                out[at++] = w.rect.left
                out[at++] = w.rect.top
                out[at++] = w.rect.right
                out[at++] = w.rect.bottom
            }
        },
        widgetValues = fields.flatMap { f -> f.widgets.map { it.value } }.toTypedArray(),
        optionCounts = IntArray(fields.size) { fields[it].options.size },
        optionValues = fields.flatMap { f -> f.options.map { it.value } }.toTypedArray(),
        optionLabels = fields.flatMap { f -> f.options.map { it.label } }.toTypedArray(),
    )

    /** The fields of [page] (zero-based) from [flat]. A kind the arrays name that this version does not know drops that field (it is not shown rather than shown wrong). */
    fun unflatten(page: Int, flat: FlatFields): List<FormField> {
        val out = ArrayList<FormField>(flat.ids.size)
        var w = 0
        var o = 0
        for (i in flat.ids.indices) {
            val widgets = (0 until flat.widgetCounts[i]).map { k ->
                val r = (w + k) * 4
                FieldWidget(PageRect(flat.widgetRects[r], flat.widgetRects[r + 1], flat.widgetRects[r + 2], flat.widgetRects[r + 3]), flat.widgetValues[w + k])
            }
            val options = (0 until flat.optionCounts[i]).map { k -> FieldOption(flat.optionValues[o + k], flat.optionLabels[o + k]) }
            w += flat.widgetCounts[i]
            o += flat.optionCounts[i]
            val kind = FormFieldKind.entries.getOrNull(flat.kinds[i]) ?: continue
            if (widgets.isEmpty()) continue
            val bits = flat.flags[i]
            out += FormField(
                id = FormFieldId(flat.ids[i]), page = page, kind = kind, label = flat.labels[i], widgets = widgets, value = flat.values[i], options = options,
                maxLength = flat.maxLengths[i], multiline = bits and FLAG_MULTILINE != 0, password = bits and FLAG_PASSWORD != 0, readOnly = bits and FLAG_READ_ONLY != 0,
                required = bits and FLAG_REQUIRED != 0, multiSelect = bits and FLAG_MULTI_SELECT != 0, editable = bits and FLAG_EDITABLE != 0,
            )
        }
        return out
    }

    /**
     * The state names a check box or radio button's normal appearance dictionary holds other than "Off" (the on-state, which is also what the radio button's export value is). [dictionary] is that
     * dictionary printed by MuPDF (`<< /Yes 12 0 R /Off 13 0 R >>`): the names that stand before an indirect reference. A name written with `#xx` is decoded.
     */
    fun onStatesOf(dictionary: String?): List<String> {
        if (dictionary.isNullOrBlank()) return emptyList()
        return Regex("/([^\\s/<>\\[\\]()]+)\\s+\\d+\\s+\\d+\\s+R").findAll(dictionary).map { decodeName(it.groupValues[1]) }.filter { it != FormFields.OFF }.toList()
    }

    /** A PDF name's `#xx` escapes turned into the characters they stand for (as UTF-8 bytes). */
    fun decodeName(name: String): String {
        if (!name.contains('#')) return name
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < name.length) {
            val c = name[i]
            val hex = if (c == '#' && i + 3 <= name.length) name.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) {
                bytes.write(hex)
                i += 3
            } else {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** The label of a field: its tooltip, else the last part of its name (`form1.page2.firstName` is "firstName"), else the name. */
    fun labelOf(tooltip: String?, name: String): String {
        val t = tooltip?.trim().orEmpty()
        if (t.isNotEmpty()) return t
        val last = name.substringAfterLast('.').trim()
        return if (last.isNotEmpty()) last else name
    }

    /** The state a check box or radio group is in: the on-state of the widget that is on, else "Off". */
    fun buttonValue(widgets: List<RawWidget>): String = widgets.firstOrNull { it.state.isNotEmpty() && it.state != FormFields.OFF }?.state ?: FormFields.OFF

    /** Whether [value] is a value a check box or radio group of these widgets can have: "Off" or one of its on-states. */
    fun isButtonValue(widgets: List<RawWidget>, value: String): Boolean = value == FormFields.OFF || widgets.any { it.onState == value }

    /**
     * Why a value cannot be given to a field, or null when it can (the engine refuses these and changes nothing): the field is read-only, a text is longer than the limit (counted in code
     * points, as [FormFields.fit] counts), a choice is not among the options (an editable drop-down accepts any text), a button state is neither "Off" nor an on-state.
     */
    fun refusalOf(field: FormField, value: String, widgets: List<RawWidget>): String? {
        if (field.readOnly) return "The field ${field.label} is read-only"
        return when (field.kind) {
            FormFieldKind.Text -> if (field.maxLength > 0 && value.codePointCount(0, value.length) > field.maxLength) "The text is longer than the field's limit of ${field.maxLength}" else null
            FormFieldKind.CheckBox, FormFieldKind.Radio -> if (isButtonValue(widgets, value)) null else "\"$value\" is not a state of the field ${field.label}"
            FormFieldKind.DropDown, FormFieldKind.List -> {
                val chosen = FormFields.chosen(value)
                when {
                    field.editable && field.kind == FormFieldKind.DropDown -> null
                    chosen.isEmpty() -> null
                    chosen.size > 1 && !field.multiSelect -> "The field ${field.label} takes one choice"
                    chosen.all { c -> field.options.any { it.value == c } } -> null
                    else -> "A choice is not one of the options of the field ${field.label}"
                }
            }
        }
    }
}
