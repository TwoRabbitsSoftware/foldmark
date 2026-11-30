// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** WO-21: the pure parts of the engine's form calls (flat arrays across the process boundary, state names, refusals). Place names only. */
class FormMappingTest {
    private fun rect(top: Float) = PageRect(10f, top, 110f, top + 20f)

    private val text = FormField(FormFieldId("form.name"), 2, FormFieldKind.Text, "Name", listOf(FieldWidget(rect(10f))), "Čačak Ćuprija", maxLength = 5, multiline = true, required = true)
    private val radio = FormField(FormFieldId("colour"), 2, FormFieldKind.Radio, "Colour", listOf(FieldWidget(rect(40f), "red"), FieldWidget(rect(70f), "green")), "green", readOnly = true)
    private val drop = FormField(
        FormFieldId("country"), 2, FormFieldKind.DropDown, "Country", listOf(FieldWidget(rect(100f))), "RS",
        options = listOf(FieldOption("RS", "Serbia"), FieldOption("DE", "Germany")), editable = true,
    )
    private val list = FormField(FormFieldId("towns"), 2, FormFieldKind.List, "Towns", listOf(FieldWidget(rect(130f))), "", options = listOf(FieldOption("a", "Šabac"), FieldOption("b", "Žabalj")), multiSelect = true)

    /** F-50: the XFA kind is decided from three facts of the file's objects (MuPDF's own `wasPureXFA` crashed the engine on Android 10). */
    @Test fun `the XFA kind is decided from the objects, hybrid with fields, pure without or when it is the dynamic kind`() {
        // no XFA: whatever else is there
        assertEquals(0, FormMapping.xfaKindOf(hasXfa = false, hasFields = false, needsRendering = false))
        assertEquals(0, FormMapping.xfaKindOf(hasXfa = false, hasFields = true, needsRendering = false))
        assertEquals(0, FormMapping.xfaKindOf(hasXfa = false, hasFields = true, needsRendering = true))
        // XFA with fields to fill: hybrid
        assertEquals(1, FormMapping.xfaKindOf(hasXfa = true, hasFields = true, needsRendering = false))
        // XFA with no fields: pure
        assertEquals(2, FormMapping.xfaKindOf(hasXfa = true, hasFields = false, needsRendering = false))
        assertEquals(2, FormMapping.xfaKindOf(hasXfa = true, hasFields = false, needsRendering = true))
        // the dynamic kind (its pages are a "please wait" placeholder) is pure even when some field is listed
        assertEquals(2, FormMapping.xfaKindOf(hasXfa = true, hasFields = true, needsRendering = true))
    }

    @Test fun `the flat arrays give the same fields back, all the flags and widgets and options`() {
        val all = listOf(text, radio, drop, list)
        assertEquals(all, FormMapping.unflatten(2, FormMapping.flatten(all)))
    }

    @Test fun `no fields give no arrays and no fields`() {
        val flat = FormMapping.flatten(emptyList())
        assertEquals(0, flat.ids.size)
        assertEquals(emptyList<FormField>(), FormMapping.unflatten(0, flat))
    }

    @Test fun `a kind this version does not know drops the field and keeps the others in step`() {
        val flat = FormMapping.flatten(listOf(text, radio, drop))
        flat.kinds[1] = 99
        assertEquals(listOf(text, drop), FormMapping.unflatten(2, flat))
    }

    @Test fun `the on-states are the names before a reference, Off left out, escapes decoded`() {
        assertEquals(listOf("Yes"), FormMapping.onStatesOf("<< /Yes 12 0 R /Off 13 0 R >>"))
        assertEquals(listOf("Yes"), FormMapping.onStatesOf("<</Off 13 0 R/Yes 12 0 R>>"))
        assertEquals(listOf("Red colour"), FormMapping.onStatesOf("<< /Red#20colour 5 0 R /Off 6 0 R >>"))
        assertEquals(listOf("Šabac"), FormMapping.onStatesOf("<< /Šabac 5 0 R >>"))
        assertEquals(emptyList<String>(), FormMapping.onStatesOf("<< /Off 6 0 R >>"))
        assertEquals(emptyList<String>(), FormMapping.onStatesOf(null))
        assertEquals(emptyList<String>(), FormMapping.onStatesOf("  "))
    }

    @Test fun `a name's hash escapes are decoded as UTF-8 and a lone hash stays`() {
        assertEquals("a b", FormMapping.decodeName("a#20b"))
        assertEquals("Š", FormMapping.decodeName("#C5#A0"))
        assertEquals("a#", FormMapping.decodeName("a#"))
        assertEquals("a#z", FormMapping.decodeName("a#z"))
        assertEquals("a#4", FormMapping.decodeName("a#4"))
    }

    @Test fun `a label is the tooltip, else the last part of the name, else the name`() {
        assertEquals("Full name", FormMapping.labelOf(" Full name ", "form1.name"))
        assertEquals("name", FormMapping.labelOf(null, "form1.page2.name"))
        assertEquals("name", FormMapping.labelOf("  ", "name"))
        assertEquals("form1.", FormMapping.labelOf(null, "form1."))
    }

    @Test fun `a check box or radio group is in the state of the widget that is on, else Off`() {
        val off = RawWidget(rect(0f), "red", "Off")
        val on = RawWidget(rect(0f), "green", "green")
        assertEquals("green", FormMapping.buttonValue(listOf(off, on)))
        assertEquals("Off", FormMapping.buttonValue(listOf(off, off)))
        assertEquals("Off", FormMapping.buttonValue(listOf(RawWidget(rect(0f), "Yes", ""))))
    }

    @Test fun `a button takes Off or one of its on-states and nothing else`() {
        val widgets = listOf(RawWidget(rect(0f), "red", "Off"), RawWidget(rect(0f), "green", "Off"))
        assertNull(FormMapping.refusalOf(radio.copy(readOnly = false), "Off", widgets))
        assertNull(FormMapping.refusalOf(radio.copy(readOnly = false), "green", widgets))
        assertNotNull(FormMapping.refusalOf(radio.copy(readOnly = false), "blue", widgets))
    }

    @Test fun `a read-only field refuses every value`() {
        assertNotNull(FormMapping.refusalOf(radio, "red", listOf(RawWidget(rect(0f), "red", "Off"))))
        assertNotNull(FormMapping.refusalOf(text.copy(readOnly = true), "x", emptyList()))
    }

    @Test fun `a text longer than the limit is refused, counted in characters and not in code units`() {
        assertNull(FormMapping.refusalOf(text, "Valje", emptyList()))
        assertNotNull(FormMapping.refusalOf(text, "Valjevo", emptyList()))
        assertNull("five characters of which one is outside the basic plane", FormMapping.refusalOf(text, "ab😀cd", emptyList()))
        assertNull(FormMapping.refusalOf(text.copy(maxLength = 0), "a very long text that has no limit at all", emptyList()))
    }

    @Test fun `a choice must be one of the options, an editable drop-down takes any text, a single choice list takes one`() {
        assertNull(FormMapping.refusalOf(drop.copy(editable = false), "DE", emptyList()))
        assertNotNull(FormMapping.refusalOf(drop.copy(editable = false), "FR", emptyList()))
        assertNull(FormMapping.refusalOf(drop, "Anything the person types", emptyList()))
        assertNull(FormMapping.refusalOf(drop.copy(editable = false), "", emptyList()))
        assertNull(FormMapping.refusalOf(list, "a\u001Fb", emptyList()))
        assertNotNull(FormMapping.refusalOf(list.copy(multiSelect = false), "a\u001Fb", emptyList()))
        assertNotNull(FormMapping.refusalOf(list, "a\u001Fz", emptyList()))
    }
}
