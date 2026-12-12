// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.PageRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-50 (WO-21): the order the form bar steps through, and what the choice list does with a tap. Place names only. */
class FormNavigationTest {
    private fun field(id: String, kind: FormFieldKind = FormFieldKind.Text, value: String = "", readOnly: Boolean = false, page: Int = 0) =
        FormField(FormFieldId(id), page, kind, id, listOf(FieldWidget(PageRect(0f, 0f, 10f, 10f))), value, readOnly = readOnly)

    private val all = listOf(
        field("name"),
        field("ref", readOnly = true),
        field("agree", FormFieldKind.CheckBox, FormFields.OFF),
        field("town", page = 1),
    )

    @Test fun `the bar steps through the fillable fields in the document's order and skips a read-only one`() {
        val order = FormNavigation.order(all)
        assertEquals(listOf("name", "agree", "town"), order.map { it.id.value })
        assertEquals("agree", FormNavigation.next(order, FormFieldId("name"))?.id?.value)
        assertEquals("town", FormNavigation.next(order, FormFieldId("agree"))?.id?.value)
        assertEquals("name", FormNavigation.previous(order, FormFieldId("agree"))?.id?.value)
    }

    @Test fun `the first Previous and the last Next go nowhere`() {
        val order = FormNavigation.order(all)
        assertNull(FormNavigation.previous(order, FormFieldId("name")))
        assertNull(FormNavigation.next(order, FormFieldId("town")))
    }

    @Test fun `with no field chosen yet Next is the first and Previous the last`() {
        val order = FormNavigation.order(all)
        assertEquals("name", FormNavigation.next(order, null)?.id?.value)
        assertEquals("town", FormNavigation.previous(order, null)?.id?.value)
        assertNull(FormNavigation.next(emptyList(), null))
    }

    @Test fun `a field that is not in the order has no next and no previous`() {
        val order = FormNavigation.order(all)
        assertNull(FormNavigation.next(order, FormFieldId("ref")))
        assertNull(FormNavigation.previous(order, FormFieldId("nobody")))
        assertNull(FormNavigation.indexOf(order, FormFieldId("ref")))
        assertEquals(2, FormNavigation.indexOf(order, FormFieldId("town")))
    }

    @Test fun `the hint counts the fields that hold something and leaves out a read-only one`() {
        val filled = listOf(
            field("name", value = "Čačak"),
            field("ref", value = "REF-001", readOnly = true),
            field("agree", FormFieldKind.CheckBox, "Yes"),
            field("size", FormFieldKind.Radio, FormFields.OFF),
            field("town"),
        )
        assertEquals(2, FormNavigation.filledCount(filled))
        assertEquals(4, FormNavigation.order(filled).size)
    }

    @Test fun `a field with boxes on two pages is one field, at its first box, filled when any of its boxes says so`() {
        // the engine lists such a field once for each page, with the same id; a radio group's page knows only its own buttons
        val boxes = listOf(
            field("size", FormFieldKind.Radio, FormFields.OFF),
            field("name"),
            field("size", FormFieldKind.Radio, "large", page = 1),
            field("town", value = "Šabac", page = 1),
            field("name", page = 1),
        )
        val order = FormNavigation.order(boxes)
        assertEquals(listOf("size", "name", "town"), order.map { it.id.value })
        assertEquals(listOf(0, 0, 1), order.map { it.page })
        assertEquals("large", order.first().value)
        assertEquals(2, FormNavigation.filledCount(boxes))
        assertEquals("name", FormNavigation.next(order, FormFieldId("size"))?.id?.value)
    }

    @Test fun `the bar's state knows where it is`() {
        val first = FormBarState("Name", 1, 3)
        assertFalse(first.canPrevious)
        assertTrue(first.canNext)
        val last = FormBarState("Town", 3, 3)
        assertTrue(last.canPrevious)
        assertFalse(last.canNext)
        val only = FormBarState("Name", 1, 1)
        assertFalse(only.canPrevious)
        assertFalse(only.canNext)
        assertThrows(IllegalArgumentException::class.java) { FormBarState("x", 0, 3) }
        assertThrows(IllegalArgumentException::class.java) { FormBarState("x", 4, 3) }
    }

    // ---------------------------------------------------------------- the choice list

    private val options = listOf(FieldOption("RS", "Serbia"), FieldOption("DE", "Germany"), FieldOption("JP", "Japan"))
    private val dropDown = FormField(FormFieldId("country"), 0, FormFieldKind.DropDown, "Country", listOf(FieldWidget(PageRect(0f, 0f, 10f, 10f))), "DE", options = options)
    private val several = dropDown.copy(id = FormFieldId("towns"), kind = FormFieldKind.List, value = "JP", multiSelect = true)

    @Test fun `a choice of one picks the row tapped, also the one already chosen, and closes`() {
        assertEquals("RS", ChoiceModel.afterTap(dropDown, "RS"))
        assertEquals("DE", ChoiceModel.afterTap(dropDown, "DE"))
        assertTrue(ChoiceModel.closesOnTap(dropDown))
        assertEquals(ChoiceHint.One, ChoiceModel.hintKind(dropDown))
        assertTrue(ChoiceModel.isSelected(dropDown, "DE"))
        assertFalse(ChoiceModel.isSelected(dropDown, "RS"))
    }

    @Test fun `a choice of several switches the row on or off and keeps the options' order`() {
        assertEquals("RS\u001FJP", ChoiceModel.afterTap(several, "RS"))
        assertEquals("", ChoiceModel.afterTap(several, "JP"))
        val two = several.copy(value = "JP\u001FRS")
        assertEquals("the same set is the same text, whatever order it was ticked in", "RS\u001FJP", ChoiceModel.afterTap(two.copy(value = "JP"), "RS"))
        assertEquals("DE\u001FJP", ChoiceModel.afterTap(two.copy(value = "JP"), "DE"))
        assertFalse(ChoiceModel.closesOnTap(several))
        assertEquals(ChoiceHint.Any, ChoiceModel.hintKind(several))
        assertTrue(ChoiceModel.takesSeveral(several))
    }

    @Test fun `only an editable drop-down offers to type your own`() {
        assertFalse(ChoiceModel.canTypeOwn(dropDown))
        assertTrue(ChoiceModel.canTypeOwn(dropDown.copy(editable = true)))
        assertFalse(ChoiceModel.canTypeOwn(several))
    }

    @Test fun `a typed answer that is not an option selects no row`() {
        val typed = dropDown.copy(editable = true, value = "Šabac")
        assertTrue(options.none { ChoiceModel.isSelected(typed, it.value) })
    }

    @Test fun `Fill in opens the first field not yet filled, the first field when all are filled, and none when there is none`() {
        val order = FormNavigation.order(
            listOf(field("name", value = "Čačak"), field("ref", readOnly = true), field("agree", FormFieldKind.CheckBox, FormFields.OFF), field("town", value = "Šabac", page = 1)),
        )
        assertEquals("the check box is the first that is not filled (the read-only one is not in the order)", "agree", FormNavigation.firstToFill(order)?.id?.value)
        val allFilled = FormNavigation.order(listOf(field("name", value = "Čačak"), field("town", value = "Šabac", page = 1)))
        assertEquals("all filled: the first field", "name", FormNavigation.firstToFill(allFilled)?.id?.value)
        assertNull(FormNavigation.firstToFill(emptyList()))
        val onlyFirstEmpty = FormNavigation.order(listOf(field("name"), field("town", value = "Šabac", page = 1)))
        assertEquals("name", FormNavigation.firstToFill(onlyFirstEmpty)?.id?.value)
        val firstFilledSecondEmptyOnPageTwo = FormNavigation.order(listOf(field("name", value = "Čačak"), field("town", page = 1)))
        assertEquals("a field of the second page can be the first to fill", "town", FormNavigation.firstToFill(firstFilledSecondEmptyOnPageTwo)?.id?.value)
    }
}
