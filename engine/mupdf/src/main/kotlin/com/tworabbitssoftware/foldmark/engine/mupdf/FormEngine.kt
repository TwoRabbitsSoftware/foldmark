// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.util.Log
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.PDFWidget
import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.PageRect

/**
 * The form calls of the engine (WO-21, F-50), on MuPDF's widget API. **Scripts never run**: the documents are opened with scripts off (check M9), and nothing here calls the form's calculate or
 * the widget's script events (`calculate()`, `setEditing(true)` and the JavaScript listener are not used), so a value is written as it is and the form's own formulas stay as they were.
 *
 * Call it only on the engine's MuPDF thread, with the page the service loaded. Every PDF object wrapper made here is destroyed on that thread when the call ends (see `EngineService.Wrappers`).
 */
internal class FormEngine {
    private val TAG = "FoldmarkForms"

    /** Why the last call that answered 3 failed (a short text for the error message). */
    @Volatile var lastFailure: String = ""
        private set

    /** The results of [setValue]. */
    companion object {
        const val DONE = 0
        const val NO_SUCH_FIELD = 1
        const val REFUSED = 2
        const val FAILED = 3

        /** How many nodes of the field tree are looked at for a script, and how many pages (the form bar reads 300 pages too). */
        private const val MAX_NODES = 5000
        private const val MAX_PAGES_FOR_SCRIPTS = 300
    }

    private class Wrappers {
        private val all = ArrayList<PDFObject>()

        fun <T : PDFObject> keep(wrapper: T?): T? {
            if (wrapper != null) all.add(wrapper)
            return wrapper
        }

        fun close() {
            all.forEach { runCatching { it.destroy() } }
            all.clear()
        }
    }

    /** One field with the widgets MuPDF gave for it. */
    private class Group(val field: FormField, val raws: List<RawWidget>, val widgets: List<PDFWidget>)

    /** What the file says about its forms, from its objects (never MuPDF's `wasPureXFA`, which crashes on api29, and never a script). */
    class Info(val acro: Boolean, val xfa: Int, val scripts: Boolean)

    fun info(pdf: PDFDocument?): Info {
        if (pdf == null) return Info(false, 0, false)
        val w = Wrappers()
        try {
            fun entry(parent: PDFObject?, key: String): PDFObject? = w.keep(parent?.get(key)?.let { w.keep(it.resolve()) })?.takeIf { !it.isNull }
            val root = entry(w.keep(pdf.trailer), "Root")
            val form = entry(root, "AcroForm")
            val fields = entry(form, "Fields")
            val acro = fields != null && fields.isArray && fields.size() > 0
            val xfa = entry(form, "XFA") != null
            val needsRendering = entry(root, "NeedsRendering")?.let { it.isBoolean && it.asBoolean() } ?: false
            val openAction = entry(root, "OpenAction")
            val scripts = (openAction != null && openAction.isDictionary && (entry(openAction, "JS") != null || entry(openAction, "S")?.let { it.isName && it.asName() == "JavaScript" } == true)) ||
                entry(root, "AA") != null || entry(entry(root, "Names"), "JavaScript") != null || (entry(form, "CO")?.let { it.isArray && it.size() > 0 } == true)
            // a script on a field or a page alone (the architect's NIT-2, cycle 70): a field's or a page's /AA (keystroke, format, calculate, open). They are only looked for, never run.
            val anyScripts = scripts || fieldHasScript(fields, w) || pageHasScript(pdf, w)
            return Info(acro, FormMapping.xfaKindOf(xfa, acro, needsRendering), anyScripts)
        } catch (_: Throwable) {
            return Info(false, 0, false)
        } finally {
            w.close()
        }
    }

    /** A field in the AcroForm's tree (or one of its kids) that has an /AA: the tree is walked breadth first, at most [MAX_NODES] nodes (a form is a few hundred). */
    private fun fieldHasScript(fields: PDFObject?, w: Wrappers): Boolean {
        if (fields == null || !fields.isArray) return false
        val queue = ArrayDeque<PDFObject>()
        for (i in 0 until fields.size()) w.keep(fields.get(i))?.let { w.keep(it.resolve()) }?.let { queue.add(it) }
        var seen = 0
        while (queue.isNotEmpty() && seen++ < MAX_NODES) {
            val node = queue.removeFirst()
            if (!node.isDictionary) continue
            if (w.keep(node.get("AA"))?.let { w.keep(it.resolve()) }?.takeIf { !it.isNull } != null) return true
            val kids = w.keep(node.get("Kids"))?.let { w.keep(it.resolve()) }
            if (kids != null && kids.isArray) for (i in 0 until kids.size()) w.keep(kids.get(i))?.let { w.keep(it.resolve()) }?.let { queue.add(it) }
        }
        return false
    }

    /** A page with an /AA (an open or close action): the first [MAX_PAGES_FOR_SCRIPTS] pages are looked at. */
    private fun pageHasScript(pdf: PDFDocument, w: Wrappers): Boolean {
        val pages = minOf(pdf.countPages(), MAX_PAGES_FOR_SCRIPTS)
        for (i in 0 until pages) {
            val page = w.keep(pdf.findPage(i)) ?: continue
            if (w.keep(page.get("AA"))?.let { w.keep(it.resolve()) }?.takeIf { !it.isNull } != null) return true
        }
        return false
    }

    /** The fillable fields of [page] (zero-based [index]), in the page's /Annots order. */
    fun fields(page: PDFPage, index: Int): List<FormField> {
        val w = Wrappers()
        val widgets = widgetsOf(page)
        try {
            return groupsOf(widgets, index, w).map { it.field }
        } finally {
            destroy(widgets)
            w.close()
        }
    }

    /**
     * Sets the field [name] of [page] to [value] and lets MuPDF write the appearance. Returns [DONE], [NO_SUCH_FIELD], [REFUSED] (nothing is changed: read-only, a text longer than the limit, a value that is
     * not a choice) or [FAILED]; [lastFailure] says why for the last two.
     */
    fun setValue(pdf: PDFDocument?, page: PDFPage, index: Int, name: String, value: String): Int {
        lastFailure = ""
        val w = Wrappers()
        val widgets = widgetsOf(page)
        try {
            val group = groupsOf(widgets, index, w).firstOrNull { it.field.id.value == name } ?: return NO_SUCH_FIELD
            val refusal = FormMapping.refusalOf(group.field, value, group.raws)
            if (refusal != null) {
                lastFailure = refusal
                return REFUSED
            }
            val first = group.widgets.first()
            val ok = when (group.field.kind) {
                FormFieldKind.Text -> first.setTextValue(value)
                FormFieldKind.CheckBox, FormFieldKind.Radio -> setButton(pdf, group, value, w)
                FormFieldKind.DropDown, FormFieldKind.List -> setChoice(pdf, group, value, w)
            }
            if (!ok) {
                lastFailure = "MuPDF did not take the value for $name"
                return FAILED
            }
            page.update()
            val after = groupsOf(widgets, index, w).firstOrNull { it.field.id.value == name }?.field?.value
            if (after != value) {
                lastFailure = "The field $name reads back as a different value than was set"
                return FAILED
            }
            return DONE
        } catch (e: Throwable) {
            lastFailure = "setting $name threw $e"
            return FAILED
        } finally {
            destroy(widgets)
            w.close()
        }
    }

    /** The state of a check box or radio group as its widgets are now (each one's /AS), read again. */
    private fun buttonNow(group: Group, w: Wrappers): String = FormMapping.buttonValue(group.widgets.map { rawOf(it, group.field.kind, w) })

    /**
     * Sets a check box or radio group to [value] ("Off" or an on-state) by writing its objects: the /AS of every widget (the on-state of the one asked for, "Off" for the others) and the /V of the field they
     * belong to, **as names**. MuPDF's own `setValue` is not used: on the test files it left a radio group alone when another button was on, and for a check box it wrote /V as a text string, which Poppler does not
     * read as "on" (device runs, 2026-11-27: the saved check box drew empty). The page is reloaded by the caller.
     */
    private fun setButton(pdf: PDFDocument?, group: Group, value: String, w: Wrappers): Boolean {
        if (buttonNow(group, w) == value) return true
        if (pdf == null) return false
        for ((i, widget) in group.widgets.withIndex()) {
            val dict = w.keep(widget.getObject()) ?: return false
            val on = group.raws[i].onState
            dict.put("AS", w.keep(pdf.newName(if (value != FormFields.OFF && on == value) value else FormFields.OFF)))
        }
        val fieldObject = fieldObjectOf(group, w) ?: return false
        fieldObject.put("V", w.keep(pdf.newName(value)))
        val ok = buttonNow(group, w) == value
        if (!ok) Log.w(TAG, "${group.field.id}: the objects were written but the group reads back as ${buttonNow(group, w)}, not $value")
        return ok
    }

    /** The object that holds the field's /V: the widget itself when it has the field's name (/T), else the parent it belongs to. */
    private fun fieldObjectOf(group: Group, w: Wrappers): PDFObject? {
        val first = w.keep(group.widgets.first().getObject()) ?: return null
        val t = w.keep(first.get("T"))
        if (t != null && !t.isNull) return first
        val parent = w.keep(first.get("Parent")?.let { w.keep(it.resolve()) })
        return if (parent != null && !parent.isNull) parent else first
    }

    /**
     * Sets a drop-down or list. MuPDF's own call takes one choice (and none clears the field); **several choices of a list are written as the field's /V array** (and the stale /I is dropped), and the
     * appearance is made again, because MuPDF has no call for that.
     */
    private fun setChoice(pdf: PDFDocument?, group: Group, value: String, w: Wrappers): Boolean {
        val chosen = FormFields.chosen(value)
        val first = group.widgets.first()
        if (chosen.size <= 1) return first.setChoiceValue(chosen.firstOrNull() ?: "")
        if (pdf == null) return false
        val field = fieldObjectOf(group, w) ?: return false
        val array = w.keep(pdf.newArray()) ?: return false
        chosen.forEach { array.push(it) }
        field.put("V", array)
        field.delete("I")
        first.update()
        return true
    }

    // ---------------------------------------------------------------- reading

    private fun widgetsOf(page: PDFPage): Array<PDFWidget> = runCatching { page.widgets }.getOrNull() ?: emptyArray()

    private fun destroy(widgets: Array<PDFWidget>) {
        widgets.forEach { runCatching { it.destroy() } }
    }

    private fun kindOf(type: Int): FormFieldKind? = when (type) {
        PDFWidget.TYPE_TEXT -> FormFieldKind.Text
        PDFWidget.TYPE_CHECKBOX -> FormFieldKind.CheckBox
        PDFWidget.TYPE_RADIOBUTTON -> FormFieldKind.Radio
        PDFWidget.TYPE_COMBOBOX -> FormFieldKind.DropDown
        PDFWidget.TYPE_LISTBOX -> FormFieldKind.List
        else -> null // push buttons, signature fields and what MuPDF does not name are not filled in here
    }

    private fun objectNumberOf(widget: PDFWidget, w: Wrappers): Int = runCatching { w.keep(widget.getObject())?.asIndirect() ?: 0 }.getOrDefault(0)

    private fun groupsOf(widgets: Array<PDFWidget>, index: Int, w: Wrappers): List<Group> {
        val byId = LinkedHashMap<String, MutableList<Pair<PDFWidget, FormFieldKind>>>()
        for (widget in widgets) {
            val kind = kindOf(runCatching { widget.fieldType }.getOrDefault(PDFWidget.TYPE_UNKNOWN)) ?: continue
            val name = runCatching { widget.name }.getOrNull().orEmpty()
            val id = name.ifEmpty { objectNumberOf(widget, w).let { if (it > 0) "obj-$it" else "" } }
            if (id.isEmpty()) continue
            byId.getOrPut(id) { ArrayList() } += widget to kind
        }
        val groups = ArrayList<Group>(byId.size)
        for ((id, members) in byId) {
            val kind = members.first().second
            val head = members.first().first
            val of = members.filter { it.second == kind }.map { it.first }
            val raws = of.map { rawOf(it, kind, w) }
            val flags = runCatching { head.fieldFlags }.getOrDefault(0)
            val readOnly = (flags and PDFWidget.FIELD_IS_READ_ONLY) != 0 || runCatching { head.isReadOnly }.getOrDefault(false)
            val multiSelect = kind == FormFieldKind.List && (flags and PDFWidget.CH_FIELD_IS_MULTI_SELECT) != 0
            val editable = kind == FormFieldKind.DropDown && (flags and PDFWidget.CH_FIELD_IS_EDIT) != 0
            val options = if (kind == FormFieldKind.DropDown || kind == FormFieldKind.List) optionsOf(head, w) else emptyList()
            val value = when (kind) {
                FormFieldKind.Text -> runCatching { head.value }.getOrNull().orEmpty()
                FormFieldKind.CheckBox, FormFieldKind.Radio -> FormMapping.buttonValue(raws)
                FormFieldKind.DropDown, FormFieldKind.List -> choiceValueOf(head, w)
            }
            val field = FormField(
                id = FormFieldId(id), page = index, kind = kind, label = FormMapping.labelOf(runCatching { head.label }.getOrNull(), id),
                widgets = of.mapIndexed { i, widget -> FieldWidget(rectOf(widget), if (kind == FormFieldKind.CheckBox || kind == FormFieldKind.Radio) raws[i].onState else "") },
                value = value, options = options, maxLength = if (kind == FormFieldKind.Text) runCatching { head.maxLen }.getOrDefault(0).coerceAtLeast(0) else 0,
                multiline = kind == FormFieldKind.Text && (flags and PDFWidget.TX_FIELD_IS_MULTILINE) != 0,
                password = kind == FormFieldKind.Text && (flags and PDFWidget.TX_FIELD_IS_PASSWORD) != 0,
                readOnly = readOnly, required = (flags and PDFWidget.FIELD_IS_REQUIRED) != 0, multiSelect = multiSelect, editable = editable,
            )
            groups += Group(field, raws, of)
        }
        return groups
    }

    private fun rectOf(widget: PDFWidget): PageRect = widget.bounds.let { PageRect(it.x0, it.y0, it.x1, it.y1) }

    /** The state of a check box or radio widget (its /AS) and the on-state its appearance has. */
    private fun rawOf(widget: PDFWidget, kind: FormFieldKind, w: Wrappers): RawWidget {
        val rect = rectOf(widget)
        if (kind != FormFieldKind.CheckBox && kind != FormFieldKind.Radio) return RawWidget(rect, "", "")
        val state = runCatching { w.keep(w.keep(widget.getObject())?.get("AS"))?.takeIf { it.isName }?.asName() }.getOrNull().orEmpty()
        val normal = runCatching { w.keep(w.keep(w.keep(widget.getObject())?.get("AP"))?.get("N"))?.let { n -> w.keep(n.resolve()) } }.getOrNull()
        val states = FormMapping.onStatesOf(runCatching { normal?.takeIf { it.isDictionary }?.toString(true, true) }.getOrNull())
        val on = states.firstOrNull() ?: state.takeIf { it.isNotEmpty() && it != FormFields.OFF } ?: "Yes"
        return RawWidget(rect, on, state.ifEmpty { FormFields.OFF })
    }

    private fun textOf(o: PDFObject?): String? = when {
        o == null || o.isNull -> null
        o.isString -> o.asString()
        o.isName -> o.asName()
        else -> null
    }

    /** The options of a drop-down or list: its /Opt entries (a text, or a pair of an export value and a label); the labels MuPDF gives when there are none. */
    private fun optionsOf(head: PDFWidget, w: Wrappers): List<FieldOption> {
        val opt = runCatching { w.keep(w.keep(head.getObject())?.getInheritable("Opt"))?.let { w.keep(it.resolve()) }?.takeIf { it.isArray } }.getOrNull()
        if (opt != null) {
            val out = ArrayList<FieldOption>()
            for (i in 0 until opt.size()) {
                val entry = w.keep(opt.get(i)?.let { w.keep(it.resolve()) }) ?: continue
                if (entry.isArray) {
                    val value = textOf(w.keep(entry.get(0))) ?: continue
                    out += FieldOption(value, textOf(w.keep(entry.get(1))) ?: value)
                } else {
                    val value = textOf(entry) ?: continue
                    out += FieldOption(value, value)
                }
            }
            return out
        }
        return runCatching { head.options }.getOrNull().orEmpty().map { FieldOption(it, it) }
    }

    /** The /V of a drop-down or list: a text, or the texts of an array joined with [FormFields.SEPARATOR]. */
    private fun choiceValueOf(head: PDFWidget, w: Wrappers): String {
        val v = runCatching { w.keep(w.keep(head.getObject())?.getInheritable("V"))?.let { w.keep(it.resolve()) } }.getOrNull() ?: return ""
        if (v.isArray) return FormFields.join((0 until v.size()).mapNotNull { textOf(w.keep(v.get(it))) })
        return textOf(v).orEmpty()
    }
}
