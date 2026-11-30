// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-50 (WO-21): the rules about a field's value that need no engine: how much of what was typed is kept, what counts as filled, and the entry that undoes itself. */
class FormFieldsTest {
    private val widget = FieldWidget(PageRect(10f, 20f, 110f, 40f))

    @Test fun `seven characters typed into a field that holds five keep five and say they were cut`() {
        val fitted = FormFields.fit("Čačak 7", maxLength = 5)
        assertEquals("Čača" + "k", fitted.text)
        assertEquals(5, fitted.text.codePointCount(0, fitted.text.length))
        assertTrue("the person is told", fitted.cut)
    }

    @Test fun `text that fits is kept whole and nothing is said`() {
        val fitted = FormFields.fit("Sabac", maxLength = 5)
        assertEquals("Sabac", fitted.text)
        assertFalse(fitted.cut)
    }

    @Test fun `a field with no limit keeps everything`() {
        val long = "Zrenjanin ".repeat(100)
        assertEquals(long, FormFields.fit(long, maxLength = 0, multiline = true).text)
        assertFalse(FormFields.fit(long, maxLength = 0, multiline = true).cut)
    }

    @Test fun `a letter that takes two units is not cut in the middle`() {
        val fitted = FormFields.fit("ab😀cd", maxLength = 3) // a, b, one emoji, c, d
        assertEquals("ab😀", fitted.text)
        assertTrue(fitted.cut)
    }

    @Test fun `a line break is kept only where the field has several lines`() {
        assertEquals("Cacak Cuprija", FormFields.fit("Cacak\nCuprija", maxLength = 0, multiline = false).text)
        assertEquals("Cacak\nCuprija", FormFields.fit("Cacak\nCuprija", maxLength = 0, multiline = true).text)
    }

    @Test fun `the message is the wording of F-50`() {
        assertEquals("This field is full: it holds up to 5 characters.", FormFields.fullMessage(5))
    }

    @Test fun `what counts as filled depends on the kind`() {
        assertFalse(FormFields.isFilled(FormFieldKind.Text, ""))
        assertTrue(FormFields.isFilled(FormFieldKind.Text, "Nis"))
        assertFalse(FormFields.isFilled(FormFieldKind.CheckBox, FormFields.OFF))
        assertTrue(FormFields.isFilled(FormFieldKind.CheckBox, "Yes"))
        assertFalse(FormFields.isFilled(FormFieldKind.Radio, FormFields.OFF))
        assertTrue(FormFields.isFilled(FormFieldKind.Radio, "green"))
        assertFalse(FormFields.isFilled(FormFieldKind.DropDown, ""))
        assertTrue(FormFields.isFilled(FormFieldKind.List, FormFields.join(listOf("a", "b"))))
    }

    @Test fun `a list's chosen values are joined and split back`() {
        val joined = FormFields.join(listOf("Čačak", "Šabac", "Žabalj"))
        assertEquals(listOf("Čačak", "Šabac", "Žabalj"), FormFields.chosen(joined))
        assertEquals(emptyList<String>(), FormFields.chosen(""))
    }

    @Test fun `a field's rectangle holds all of its widgets`() {
        val radio = FormField(
            FormFieldId("colour"), 0, FormFieldKind.Radio, "Colour",
            listOf(FieldWidget(PageRect(10f, 10f, 30f, 30f), "red"), FieldWidget(PageRect(50f, 12f, 70f, 40f), "green")), FormFields.OFF,
        )
        assertEquals(PageRect(10f, 10f, 70f, 40f), radio.rect)
    }

    @Test fun `a form entry's opposite is the same entry the other way round, and undoing it twice is the entry`() {
        val entry = EditOp.SetField(2, FormFieldId("fullName"), "", "Zlatibor Homes")
        assertEquals(EditOp.SetField(2, FormFieldId("fullName"), "Zlatibor Homes", ""), entry.opposite())
        assertEquals(entry, entry.opposite()!!.opposite())
        assertTrue(entry.isUndoable)
        assertEquals(listOf(2), entry.pages)
    }

    @Test fun `a field has a name`() {
        try {
            FormFieldId("")
            throw AssertionError("an empty name was accepted")
        } catch (_: IllegalArgumentException) {
            // as it should
        }
        assertEquals("agree", widget.let { FormFieldId("agree").value })
    }
}
