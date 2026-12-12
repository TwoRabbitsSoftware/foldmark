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

        /** A content stream that shows any text. */
        private val SHOWS_TEXT = Regex("T[jJ]\\b")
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
            fun entry(parent: PDFObject?, key: String): PDFObject? = w.keep(parent?.get(key))?.let { w.keep(it.resolve()) }?.takeIf { !it.isNull }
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
            val button = group.field.kind == FormFieldKind.CheckBox || group.field.kind == FormFieldKind.Radio
            // A check box or button group may have boxes on several pages. They are one field: all of them are looked at and written (K24).
            val elsewhere = if (button && pdf != null) fieldObjectOf(group, w)?.let { boxesElsewhere(pdf, it, group, index, w) } else null
            try {
                val boxes = if (elsewhere == null) group else Group(group.field, group.raws + elsewhere.widgets.map { rawOf(it, group.field.kind, w) }, group.widgets + elsewhere.widgets)
                val refusal = FormMapping.refusalOf(group.field, value, boxes.raws)
                if (refusal != null) {
                    lastFailure = refusal
                    return REFUSED
                }
                val first = group.widgets.first()
                val ok = when (group.field.kind) {
                    FormFieldKind.Text -> first.setTextValue(value).also { if (it) drawBoxesElsewhere(pdf, group, index, w) }
                    FormFieldKind.CheckBox, FormFieldKind.Radio -> setButton(pdf, boxes, value, w)
                    FormFieldKind.DropDown, FormFieldKind.List -> setChoice(pdf, group, value, index, w)
                }
                if (!ok) {
                    lastFailure = "MuPDF did not take the value for $name"
                    return FAILED
                }
                page.update()
                // a button's state is read from all its boxes: the one that is on may stand on another page than this
                val after = if (button) buttonNow(boxes, w) else groupsOf(widgets, index, w).firstOrNull { it.field.id.value == name }?.field?.value
                if (after != value) {
                    lastFailure = "The field $name reads back as a different value than was set"
                    return FAILED
                }
                return DONE
            } finally {
                elsewhere?.close()
            }
        } catch (e: Throwable) {
            lastFailure = "setting $name threw $e"
            return FAILED
        } finally {
            destroy(widgets)
            w.close()
        }
    }

    /**
     * The boxes of a text field or drop-down that stand on other pages are drawn with its value now. MuPDF draws a box when its page is loaded, so one whose page is not shown before the save would be saved
     * with no drawing, or with the one of an earlier value, and another PDF app would show the field with two texts (K25).
     */
    private fun drawBoxesElsewhere(pdf: PDFDocument?, group: Group, index: Int, w: Wrappers) {
        if (pdf == null) return
        val field = fieldObjectOf(group, w) ?: return
        val elsewhere = boxesElsewhere(pdf, field, group, index, w) ?: return
        try {
            for (widget in elsewhere.widgets) drawBox(pdf, group, widget, w)
        } finally {
            elsewhere.close()
        }
    }

    /**
     * Has MuPDF draw [widget]'s box again from the field's value. A drop-down is drawn with the **name** of its choice, not the saved value (K26): MuPDF draws the /V it finds, a code such as "3" or "DE" where the
     * person chose "Tisa" or "Germany". So the field is given the name as its /V for the moment of drawing, and then the value again.
     */
    private fun drawBox(pdf: PDFDocument?, group: Group, widget: PDFWidget, w: Wrappers) {
        val field = if (pdf != null && group.field.kind == FormFieldKind.DropDown) fieldObjectOf(group, w) else null
        val shown = field?.let { shownFor(group.field, choiceValueOf(widget, w)) }
        val value = if (shown != null) w.keep(field.get("V"))?.takeIf { !it.isNull } else null
        if (field == null || pdf == null || shown == null || value == null) {
            widget.requestResynthesis()
            widget.update()
            return
        }
        field.put("V", w.keep(pdf.newString(shown)))
        try {
            widget.requestResynthesis()
            widget.update()
        } finally {
            field.put("V", value)
        }
    }

    /** What a drop-down shows for the saved [value]: the name of the choice that has it, when that is another text; null when it shows the value itself (also a text typed into an editable drop-down). */
    private fun shownFor(field: FormField, value: String): String? = field.options.firstOrNull { it.value == value }?.label?.takeIf { it != value }

    /** The state of a check box or radio group as its widgets are now (each one's /AS), read again. */
    private fun buttonNow(group: Group, w: Wrappers): String = FormMapping.buttonValue(group.widgets.map { rawOf(it, group.field.kind, w) })

    /**
     * Sets a check box or radio group to [value] ("Off" or an on-state) by writing its objects: the /AS of every widget, on every page (the on-state of the one asked for, "Off" for the others) and the /V of the field they
     * belong to, **as names**. MuPDF's own `setValue` is not used: on the test files it left a radio group alone when another button was on, and for a check box it wrote /V as a text string, which Poppler does not
     * read as "on" (device runs, 2026-11-27: the saved check box drew empty). The page is reloaded by the caller.
     */
    private fun setButton(pdf: PDFDocument?, group: Group, value: String, w: Wrappers): Boolean {
        // written also when one box shows the value already: another may still be on, or off (K24)
        if (pdf == null) return buttonNow(group, w) == value
        for ((i, widget) in group.widgets.withIndex()) {
            val dict = w.keep(widget.getObject()) ?: return false
            val on = group.raws[i].onState
            dict.put("AS", w.keep(pdf.newName(if (value != FormFields.OFF && on == value) value else FormFields.OFF)))
        }
        val fieldObject = fieldObjectOf(group, w) ?: return false
        fieldObject.put("V", w.keep(pdf.newName(value)))
        val ok = buttonNow(group, w) == value
        if (!ok) {
            Log.d(TAG, "${group.field.id}: reads back as ${buttonNow(group, w)}, not $value")
            Log.w(TAG, "the objects of a button group were written but it reads back as another state")
        }
        return ok
    }

    /** The object that holds the field's /V: the widget itself when it has the field's name (/T), else the parent it belongs to. */
    private fun fieldObjectOf(group: Group, w: Wrappers): PDFObject? {
        val first = w.keep(group.widgets.first().getObject()) ?: return null
        val t = w.keep(first.get("T"))
        if (t != null && !t.isNull) return first
        val parent = w.keep(first.get("Parent"))?.let { w.keep(it.resolve()) }
        return if (parent != null && !parent.isNull) parent else first
    }

    /**
     * Sets a drop-down or list. MuPDF's own call takes one choice (and none clears the field) and draws the appearance; **several choices of a list are written as the field's /V array**, after that call, because
     * MuPDF has none for them. A list then gets what another PDF app needs to show the picks ([writeSelection]).
     */
    private fun setChoice(pdf: PDFDocument?, group: Group, value: String, index: Int, w: Wrappers): Boolean {
        val chosen = FormFields.chosen(value)
        val first = group.widgets.first()
        if (!first.setChoiceValue(chosen.firstOrNull() ?: "")) return false
        val list = group.field.kind == FormFieldKind.List
        if (!list && chosen.size == 1) {
            if (pdf != null) group.widgets.forEach { drawBox(pdf, group, it, w) }
            drawBoxesElsewhere(pdf, group, index, w)
            return true
        }
        if (pdf == null) return false
        val field = fieldObjectOf(group, w) ?: return false
        // MuPDF writes nothing when the value it reads is the one asked for, and it reads several picks (an array) as "": so "none" is written here
        if (chosen.isEmpty()) field.put("V", w.keep(pdf.newString("")))
        // The drawing is made again, from the value alone, also where MuPDF saw no change (one pick became several): the one before may be shaded, and scrolled, for the picks before.
        if (list) {
            field.delete("I")
            field.delete("TI")
        }
        // A list or drop-down may have boxes on other pages: they are drawn now too. MuPDF would draw such a box when its page is next loaded, without the parent's choices, and never one whose page is not loaded (K21, K25).
        val elsewhere = boxesElsewhere(pdf, field, group, index, w)
        try {
            val boxes = group.widgets + elsewhere?.widgets.orEmpty()
            for (widget in boxes) {
                // made before the objects below, which MuPDF does not draw from
                if (list) {
                    drawList(pdf, widget, w.keep(widget.getObject()) ?: continue, 0, w)
                } else {
                    drawBox(pdf, group, widget, w)
                }
            }
            if (chosen.size > 1) {
                // PDF text strings (newString: ASCII, or UTF-16 behind its mark). push(String) writes the raw UTF-8, which other apps read as nonsense (K18)
                val texts = chosen.map { w.keep(pdf.newString(it)) ?: return false }
                field.put("V", arrayOfObjects(pdf, texts, w) ?: return false)
            }
            if (list) writeSelection(pdf, group, field, boxes, chosen, w)
        } finally {
            elsewhere?.close()
        }
        return true
    }

    /** The boxes of a field that stand on other pages than the one being filled, and those pages, held open while they are drawn. */
    private class Elsewhere(val widgets: List<PDFWidget>, private val pages: List<PDFPage>) {
        fun close() {
            widgets.forEach { runCatching { it.destroy() } }
            pages.forEach { runCatching { it.destroy() } }
        }
    }

    private fun boxesElsewhere(pdf: PDFDocument, field: PDFObject, group: Group, index: Int, w: Wrappers): Elsewhere? {
        val kids = w.keep(field.get("Kids"))?.takeIf { it.isArray } ?: return null
        val here = group.widgets.map { objectNumberOf(it, w) }.toSet()
        val away = (0 until kids.size()).mapNotNull { w.keep(kids.get(it))?.asIndirect() }.filter { it > 0 && it !in here }.toSet()
        if (away.isEmpty()) return null
        val widgets = ArrayList<PDFWidget>()
        val pages = ArrayList<PDFPage>()
        // which pages they are on is read from the pages' /Annots (a box need not say it itself), and only those pages are loaded
        for (i in 0 until pdf.countPages()) {
            if (i == index) continue
            val annots = w.keep(w.keep(pdf.findPage(i))?.get("Annots"))?.takeIf { it.isArray } ?: continue
            if ((0 until annots.size()).none { w.keep(annots.get(it))?.asIndirect() in away }) continue
            val page = pdf.loadPage(i) as? PDFPage ?: continue
            pages += page
            for (widget in widgetsOf(page)) {
                if (objectNumberOf(widget, w) in away) widgets += widget else runCatching { widget.destroy() }
            }
        }
        return Elsewhere(widgets, pages)
    }

    /**
     * What another PDF app shows a list's picks from, as Acrobat writes it (known issue K3): /I (the picked options' places, in order), and the appearance with the picked rows shaded ([ListAppearance]), the list
     * begun at /TI when the picks lie below the box. MuPDF's own appearance of a list marks none, and with several picks the field had no appearance at all. A widget whose appearance is not as MuPDF writes it
     * keeps it (the values are right either way).
     */
    private fun writeSelection(pdf: PDFDocument, group: Group, field: PDFObject, boxes: List<PDFWidget>, chosen: List<String>, w: Wrappers) {
        val places = placesOf(group.field, chosen)
        if (places.isEmpty()) return
        val indices = w.keep(pdf.newArray()) ?: return
        places.forEach { indices.push(it) }
        field.put("I", indices)
        var scrolledTo = 0
        for (widget in boxes) {
            val dict = w.keep(widget.getObject()) ?: continue
            scrolledTo = shadeBox(pdf, group, widget, dict, places, w) ?: scrolledTo
        }
        if (scrolledTo > 0) field.put("TI", scrolledTo)
    }

    private fun placesOf(field: FormField, chosen: List<String>): List<Int> = chosen.map { value -> field.options.indexOfFirst { it.value == value } }.filter { it >= 0 }.sorted()

    /**
     * Shades the picks at [places] in the widget's drawing, drawn again from further down when they lie below its box. Returns the option the list begins at, or null when the drawing is not one to shade.
     */
    private fun shadeBox(pdf: PDFDocument, group: Group, widget: PDFWidget, dict: PDFObject, places: List<Int>, w: Wrappers): Int? {
        var drawing = listDrawingOf(dict, w)
        if (drawing == null) {
            warnOfField(group, "a list has no appearance to shade")
            return null
        }
        val top = ListAppearance.topFor(drawing.content, drawing.height, places)
        if (top != null && top > 0) {
            drawList(pdf, widget, dict, top, w)
            drawing = listDrawingOf(dict, w)
        }
        val shaded = if (top == null || drawing == null) null else ListAppearance.shade(drawing.content, drawing.width, places.map { it - top })
        if (top == null || drawing == null || shaded == null) {
            warnOfField(group, "a list's appearance is not one to shade")
            return null
        }
        val buffer = com.artifex.mupdf.fitz.Buffer()
        try {
            buffer.writeBytes(shaded.toByteArray(Charsets.ISO_8859_1))
            drawing.stream.writeStream(buffer)
        } finally {
            buffer.destroy()
        }
        return top
    }

    /** A widget's normal appearance: the stream (the reference, which is what can be read and written), its text, and the size of its box. */
    private class ListDrawing(val stream: PDFObject, val content: String, val width: Float, val height: Float)

    private fun listDrawingOf(dict: PDFObject, w: Wrappers): ListDrawing? {
        val stream = w.keep(w.keep(dict.get("AP"))?.get("N"))?.takeIf { it.isStream } ?: return null
        val box = w.keep(stream.get("BBox"))?.takeIf { it.isArray && it.size() == 4 } ?: return null
        val edges = (0 until 4).map { w.keep(box.get(it))?.asFloat() ?: 0f }
        return ListDrawing(stream, String(stream.readStream(), Charsets.ISO_8859_1), edges[2] - edges[0], edges[3] - edges[1])
    }

    /**
     * Has MuPDF draw the widget's list, beginning at the option [top]. MuPDF takes a list's rows from the widget's **own** /Opt (choices on the parent field, shared by its boxes, are not seen: no row is drawn,
     * K19) and always from the first, with a composite font only the rows that fit the box. Where that is not what is wanted, the widget is given the rows to draw for a moment, and then what it had.
     */
    private fun drawList(pdf: PDFDocument, widget: PDFWidget, dict: PDFObject, top: Int, w: Wrappers) {
        val own = w.keep(dict.get("Opt"))?.takeIf { !it.isNull }
        var lent: PDFObject? = null
        if (own == null || top > 0) {
            val all = w.keep(dict.getInheritable("Opt"))?.takeIf { it.isArray }
            if (all != null) lent = arrayOfObjects(pdf, (top until all.size()).mapNotNull { w.keep(all.get(it)) }, w)
        }
        if (lent != null) dict.put("Opt", lent)
        try {
            widget.requestResynthesis()
            widget.update()
        } finally {
            if (lent != null) {
                if (own == null) dict.delete("Opt") else dict.put("Opt", own)
            }
        }
    }

    /**
     * A new array of [items]. **Each is put in its place, never pushed:** MuPDF's Java binding drops a reference of the object it is given to push, so a wrapper destroyed afterwards frees what the array, and
     * whatever else holds the object, still uses (a list's choices were lost that way). put takes a reference of its own.
     */
    private fun arrayOfObjects(pdf: PDFDocument, items: List<PDFObject>, w: Wrappers): PDFObject? {
        val array = w.keep(pdf.newArray()) ?: return null
        items.indices.forEach { array.push(0) }
        items.forEachIndexed { i, item -> array.put(i, item) }
        return array
    }

    /**
     * A list box whose choices sit on the parent field would be shown by MuPDF with no rows (K19, K22): such a box without them is drawn with them as its page is loaded, with the picks it has shaded. That is a
     * box with no drawing, or one that shows no text; and every such box where the file asks for all fields to be drawn anew (/NeedAppearances, which MuPDF does as it loads a page; the flag stays as it is).
     * **In memory only:** the file is not written by opening it. A box that brought its own drawing with rows keeps it.
     */
    fun drawListsLeftEmpty(pdf: PDFDocument?, page: PDFPage, index: Int) {
        if (pdf == null) return
        val w = Wrappers()
        val widgets = widgetsOf(page)
        try {
            if (widgets.none { it.isListBox || it.fieldType == PDFWidget.TYPE_COMBOBOX }) return
            val drawnAnew = asksForAppearances(pdf, w)
            for (group in groupsOf(widgets, index, w)) {
                if (group.field.kind == FormFieldKind.DropDown) {
                    // MuPDF shows a drop-down's saved value ("3"), not the name of the choice ("Tisa"), where the box has no drawing or the form has it drawn anew (K26)
                    for (widget in group.widgets) {
                        val dict = w.keep(widget.getObject()) ?: continue
                        if (!drawnAnew && listDrawingOf(dict, w) != null) continue
                        if (shownFor(group.field, choiceValueOf(widget, w)) != null) drawBox(pdf, group, widget, w)
                    }
                    continue
                }
                if (group.field.kind != FormFieldKind.List) continue
                val empty = group.widgets.mapNotNull { widget -> w.keep(widget.getObject())?.takeIf { showsNoRows(it, drawnAnew, w) }?.let { widget to it } }
                for ((widget, dict) in empty) drawList(pdf, widget, dict, 0, w)
                val places = placesOf(group.field, FormFields.chosen(group.field.value))
                if (places.isNotEmpty()) for ((widget, dict) in empty) shadeBox(pdf, group, widget, dict, places, w)
            }
        } finally {
            destroy(widgets)
            w.close()
        }
    }

    private fun showsNoRows(dict: PDFObject, drawnAnew: Boolean, w: Wrappers): Boolean {
        if (w.keep(dict.get("Opt"))?.takeIf { !it.isNull } != null) return false
        if (drawnAnew) return true
        val drawing = listDrawingOf(dict, w) ?: return true
        return !SHOWS_TEXT.containsMatchIn(drawing.content)
    }

    private fun asksForAppearances(pdf: PDFDocument, w: Wrappers): Boolean {
        fun entry(parent: PDFObject?, key: String): PDFObject? = w.keep(parent?.get(key))?.let { w.keep(it.resolve()) }?.takeIf { !it.isNull }
        val flag = entry(entry(entry(w.keep(pdf.trailer), "Root"), "AcroForm"), "NeedAppearances")
        return flag != null && flag.isBoolean && flag.asBoolean()
    }

    /**
     * A warning the store build keeps (`Log.w`) says [what] happened and nothing from the document or the person: no field name, no value (09 Privacy). Which field it was goes to a debug line, which the release
     * build strips.
     */
    private fun warnOfField(group: Group, what: String) {
        Log.d(TAG, "${group.field.id}: $what")
        Log.w(TAG, what)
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
                val entry = w.keep(opt.get(i))?.let { w.keep(it.resolve()) } ?: continue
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
