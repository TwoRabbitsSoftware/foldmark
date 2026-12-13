// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.XfaKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** F-50 (WO-21): what the forms of a document do on a tap, on Next and Previous, on typing and on Done, with a fake document. Place names only. */
class FormsControllerTest {
    /** A document of form fields in memory: it refuses what the engine refuses (read-only, a text too long, a value that is not a choice). */
    private class FakePort(var fields: Map<Int, List<FormField>>, var infoNow: FormInfo = FormInfo(true, XfaKind.None)) : FormsPort {
        override val pageCount get() = (fields.keys.maxOrNull() ?: 0) + 1
        override var readOnly = false
        override var heldBack = false

        /** What the author allows; [askFails] answers fail first (the engine died at that moment); [asked] counts the questions. */
        var allowed = true
        var askFails = 0
        var asked = 0
        override suspend fun fillAllowed(): Boolean {
            asked++
            if (askFails > 0) {
                askFails--
                throw IOException("no answer")
            }
            return allowed
        }

        /** The one-time notices remembered for this document (the store of the app, in memory); [memoryBroken]: it cannot be read or written. */
        val remembered = HashSet<FormNotice>()
        var memoryBroken = false
        override suspend fun noticeShown(notice: FormNotice): Boolean = if (memoryBroken) throw IOException("no disk") else notice in remembered
        override suspend fun markNoticeShown(notice: FormNotice) {
            if (memoryBroken) throw IOException("no disk")
            remembered += notice
        }
        val sets = ArrayList<String>()

        /** The other pages each entry named (K27): the pages whose pictures the session draws again with the entry's own. */
        val alsoOn = ArrayList<List<Int>>()
        var refuseAll = false

        override suspend fun info() = infoNow

        /** The document's number ([FormsPort.documents]); a test moves it to say "the session opened the document again". */
        val documentNumber = MutableStateFlow(1)
        override val documents: kotlinx.coroutines.flow.Flow<Int> get() = documentNumber

        /** How many times a page's fields were read. */
        var fieldReads = 0

        override suspend fun fields(page: Int): List<FormField> {
            fieldReads++
            return fields[page].orEmpty()
        }

        override suspend fun set(page: Int, id: FormFieldId, value: String, alsoOn: List<Int>) {
            val list = fields.getValue(page)
            val field = list.firstOrNull { it.id == id } ?: throw IOException("no field $id")
            if (refuseAll || field.readOnly) throw IOException("refused")
            if (field.kind == FormFieldKind.Text && field.maxLength > 0 && value.codePointCount(0, value.length) > field.maxLength) throw IOException("too long")
            if (field.kind == FormFieldKind.Radio && value != FormFields.OFF && field.widgets.none { it.value == value }) throw IOException("no such button on this page")
            sets += "$id=$value"
            this.alsoOn += alsoOn
            holds(id, value)
        }

        /** The document's value of the field [id], as every page that shows it reads it: a radio group's page knows only its own buttons. */
        fun holds(id: FormFieldId, value: String) {
            fields = fields.mapValues { (_, list) ->
                list.map {
                    if (it.id != id) it else it.copy(value = if (it.kind == FormFieldKind.Radio && it.widgets.none { w -> w.value == value }) FormFields.OFF else value)
                }
            }
        }
    }

    private fun w(top: Float, v: String = "") = FieldWidget(PageRect(50f, top, 250f, top + 20f), v)

    private val name = FormField(FormFieldId("name"), 0, FormFieldKind.Text, "Full name", listOf(w(100f)), "")
    private val code = FormField(FormFieldId("code"), 0, FormFieldKind.Text, "Code", listOf(w(130f)), "", maxLength = 5)
    private val agree = FormField(FormFieldId("agree"), 0, FormFieldKind.CheckBox, "I agree", listOf(w(160f, "Yes")), FormFields.OFF)
    private val colour = FormField(FormFieldId("colour"), 0, FormFieldKind.Radio, "Colour", listOf(w(190f, "red"), w(220f, "green")), FormFields.OFF)
    private val country = FormField(FormFieldId("country"), 0, FormFieldKind.DropDown, "Country", listOf(w(250f)), "", options = listOf(FieldOption("RS", "Serbia"), FieldOption("DE", "Germany")))
    private val ref = FormField(FormFieldId("ref"), 0, FormFieldKind.Text, "Reference", listOf(w(280f)), "REF-001", readOnly = true)
    private val town = FormField(FormFieldId("town"), 1, FormFieldKind.Text, "Town", listOf(w(100f)), "")

    private fun port() = FakePort(mapOf(0 to listOf(name, code, agree, colour, country, ref), 1 to listOf(town)))

    private suspend fun loaded(p: FakePort = port()): Pair<FormsController, FakePort> = FormsController(p).also { it.load() } to p

    // ---------------------------------------------------------------- loading and the strip

    @Test fun `a form is loaded page by page and the hint counts what is filled`() = runTest {
        val (c, _) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Čačak"), code, ref), 1 to listOf(town))))
        assertTrue(c.loaded)
        assertTrue(c.fillable)
        assertEquals("the read-only field is not counted", 3, c.total)
        assertEquals(1, c.filled)
        assertTrue(c.hintShown)
    }

    @Test fun `a document without a form has no hint, no notice and nothing loaded`() = runTest {
        val (c, _) = loaded(FakePort(emptyMap(), FormInfo.NONE))
        assertTrue(c.loaded)
        assertFalse(c.fillable)
        assertFalse(c.hintShown)
        assertNull(c.noticeNow(held = false))
    }

    @Test fun `a pure XFA form is told and has nothing to fill, no hint`() = runTest {
        val (c, _) = loaded(FakePort(emptyMap(), FormInfo(false, XfaKind.Pure)))
        assertEquals(FormNotice.XfaPure, c.noticeNow(held = false))
        assertFalse(c.hintShown)
        assertEquals(0, c.total)
    }

    @Test fun `one notice at a time, the Adobe one first, each shown once, and one that is held waits`() = runTest {
        val (c, _) = loaded(FakePort(mapOf(0 to listOf(name)), FormInfo(true, XfaKind.Hybrid, hasScripts = true)))
        assertNull("a notice of the viewer's own is showing: this one waits", c.noticeNow(held = true))
        assertEquals(FormNotice.XfaHybrid, c.noticeNow(held = false))
        c.closeNotice(FormNotice.XfaHybrid)
        assertEquals("then the one about scripts", FormNotice.ScriptsNotRun, c.noticeNow(held = false))
        c.closeNotice(FormNotice.ScriptsNotRun)
        assertNull("and never again", c.noticeNow(held = false))
        assertTrue("the hint stays", c.hintShown)
    }

    @Test fun `scripts not run is said for a form with scripts and not for one without`() = runTest {
        val (withScripts, _) = loaded(FakePort(mapOf(0 to listOf(name)), FormInfo(true, XfaKind.None, hasScripts = true)))
        assertEquals(FormNotice.ScriptsNotRun, withScripts.noticeNow(false))
        val (without, _) = loaded()
        assertNull(without.noticeNow(false))
    }

    // ---------------------------------------------------------------- taps

    @Test fun `a tap on a text field opens the editor with what it holds, and Done makes the entry once`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 110f)
        assertEquals(FormFieldId("name"), c.active)
        assertTrue(c.editing)
        c.typed("Čačak")
        assertTrue("nothing is entered while typing", p.sets.isEmpty())
        c.done()
        assertEquals(listOf("name=Čačak"), p.sets)
        assertNull(c.active)
        assertFalse(c.editing)
    }

    @Test fun `five of seven typed characters are kept and the person is told why`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 140f) // the 5-character field
        c.typed("Valjevo")
        assertEquals("Valje", c.draft)
        assertEquals(FormMessage.Full(5), c.message)
        assertEquals("This field is full: it holds up to 5 characters.", FormFields.fullMessage(5))
        c.done()
        assertEquals(listOf("code=Valje"), p.sets)
        assertEquals("Valje", c.fieldsOf(0).first { it.id.value == "code" }.value)
    }

    @Test fun `an unchanged field is not entered and a tap elsewhere ends the filling`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 110f)
        c.tap(0, 400f, 700f) // nowhere near a field
        assertNull(c.active)
        assertTrue(p.sets.isEmpty())
    }

    @Test fun `a tap on a check box switches it, and again switches it back`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 60f, 170f)
        assertEquals(listOf("agree=Yes"), p.sets)
        c.tap(0, 60f, 170f)
        assertEquals(listOf("agree=Yes", "agree=Off"), p.sets)
    }

    @Test fun `a tap on a radio button chooses that button and a tap on the chosen one changes nothing`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 230f) // green
        assertEquals(listOf("colour=green"), p.sets)
        c.tap(0, 100f, 230f)
        assertEquals("the chosen button again: no new entry", listOf("colour=green"), p.sets)
        c.tap(0, 100f, 200f) // red
        assertEquals("colour=red", p.sets.last())
    }

    @Test fun `a tap on a drop-down opens the choice list and a row makes the entry`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 260f)
        assertTrue(c.sheetOpen)
        assertEquals(FormFieldId("country"), c.active)
        c.choose("DE")
        assertEquals(listOf("country=DE"), p.sets)
    }

    @Test fun `a read-only field is not filled in, the person is told`() = runTest {
        val (c, p) = loaded()
        c.tap(0, 100f, 290f)
        assertEquals(FormMessage.ReadOnly, c.message)
        assertNull(c.active)
        assertTrue(p.sets.isEmpty())
    }

    @Test fun `a read-only document fills nothing in`() = runTest {
        val p = port().also { it.readOnly = true }
        val (c, _) = loaded(p)
        c.tap(0, 100f, 110f)
        assertEquals(FormMessage.ReadOnly, c.message)
        assertNull(c.active)
    }

    @Test fun `an entry the engine refuses changes nothing and the person is told`() = runTest {
        val p = port().also { it.refuseAll = true }
        val (c, _) = loaded(p)
        c.tap(0, 60f, 170f)
        assertEquals(FormMessage.NotSaved, c.message)
        assertEquals(FormFields.OFF, c.fieldsOf(0).first { it.id.value == "agree" }.value)
    }

    // ---------------------------------------------------------------- the bar

    @Test fun `Next and Previous step through the fillable fields in order, skip the read-only one, and stop at the ends`() = runTest {
        val (c, _) = loaded()
        c.next()
        assertEquals(FormFieldId("name"), c.active)
        c.next()
        assertEquals(FormFieldId("code"), c.active)
        c.next()
        c.next()
        c.next()
        assertEquals(FormFieldId("country"), c.active)
        c.next()
        assertEquals("the read-only field is skipped, the next is on page 2", FormFieldId("town"), c.active)
        c.next()
        assertEquals("the last Next goes nowhere", FormFieldId("town"), c.active)
        c.previous()
        assertEquals(FormFieldId("country"), c.active)
        assertEquals(FormBarState("Country", 5, 6), c.barState())
    }

    @Test fun `Next onto a check box only makes it active, the bar's own button switches it`() = runTest {
        val (c, p) = loaded()
        c.next()
        c.next()
        c.next()
        assertEquals(FormFieldId("agree"), c.active)
        assertTrue("nothing was switched by arriving", p.sets.isEmpty())
        c.toggleActiveCheckBox()
        assertEquals(listOf("agree=Yes"), p.sets)
    }

    @Test fun `Next onto a radio group opens its choice list with the buttons, and Next onto text commits what was typed`() = runTest {
        val (c, p) = loaded()
        c.next()
        c.typed("Šabac")
        c.next() // commits the name, goes to the code
        assertEquals(listOf("name=Šabac"), p.sets)
        c.next()
        c.next()
        assertEquals(FormFieldId("colour"), c.active)
        assertTrue(c.sheetOpen)
        assertEquals(listOf("red", "green"), c.sheetField()!!.options.map { it.value })
        c.choose("green")
        assertEquals("colour=green", p.sets.last())
    }

    @Test fun `the bar says which field and which place`() = runTest {
        val (c, _) = loaded()
        assertNull(c.barState())
        c.tap(0, 100f, 140f)
        assertEquals(FormBarState("Code", 2, 6), c.barState())
    }

    // ---------------------------------------------------------------- the document changes under it

    @Test fun `a page drawn again (an undo, a redo, a reload) has its fields read again`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded()
        val revisions = MutableStateFlow(mapOf(0 to 1))
        val job = launch { c.follow(revisions) }
        // something else changed the document (the session's undo): the controller was not asked
        p.fields = p.fields + (0 to p.fields.getValue(0).map { if (it.id.value == "name") it.copy(value = "Nis") else it })
        revisions.value = mapOf(0 to 2)
        assertEquals("Nis", c.fieldsOf(0).first { it.id.value == "name" }.value)
        job.cancel()
    }

    @Test fun `reveal is asked for the field when it becomes the active one`() = runTest {
        val (c, _) = loaded()
        val asked = ArrayList<Pair<Int, PageRect>>()
        c.reveal = { page, rect -> asked += page to rect }
        c.tap(0, 100f, 140f)
        assertEquals(1, asked.size)
        assertEquals(0, asked.single().first)
        assertEquals(PageRect(50f, 130f, 250f, 150f), asked.single().second)
    }

    @Test fun `fields are read on the first 300 pages, a field after that is not in the bar or the count`() = runTest {
        val late = town.copy(id = FormFieldId("late"), page = 300)
        val (c, _) = loaded(FakePort(mapOf(0 to listOf(name), 299 to listOf(town.copy(id = FormFieldId("last"), page = 299)), 300 to listOf(late))))
        assertEquals("the 300th page is the last one read", listOf("name", "last"), c.order.map { it.id.value })
        assertEquals(2, c.total)
        assertTrue(c.fieldsOf(300).isEmpty())
    }

    // ---------------------------------------------------------------- Fill in (a way in without a finger, 08 Level 1)

    @Test fun `Fill in opens the first field not yet filled, and the first field when all are filled`() = runTest {
        val (c, _) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Čačak"), code, ref, agree.copy(value = "Yes")), 1 to listOf(town))))
        c.fillIn()
        assertEquals("the first one that is empty, in the bar's order (the read-only one is not in it)", "code", c.active?.value)
        assertEquals("the code is the second of the four the bar steps through", 2, c.barState()!!.position)
        val allFilled = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Šabac"), agree.copy(value = "Yes"))))).first
        allFilled.fillIn()
        assertEquals("all filled: the first field", "name", allFilled.active?.value)
    }

    @Test fun `Fill in then Next reaches every field that can be filled, as a keyboard or TalkBack user would`() = runTest {
        val (c, _) = loaded()
        c.fillIn()
        val reached = arrayListOf(c.active!!.value)
        while (true) {
            val before = c.active
            c.next()
            if (c.active == before) break
            reached += c.active!!.value
        }
        assertEquals(c.order.map { it.id.value }, reached)
        assertEquals("every fillable field of two pages, the read-only one left out", listOf("name", "code", "agree", "colour", "country", "town"), reached)
    }

    @Test fun `Fill in on a form with nothing to fill does nothing`() = runTest {
        val (c, _) = loaded(FakePort(mapOf(0 to listOf(ref)), FormInfo(true, XfaKind.None)))
        c.fillIn()
        assertNull(c.active)
    }

    // ---------------------------------------------------------------- the author's restriction (F-04, fail closed)

    @Test fun `a file that does not allow filling shows D-12 on a tap and fills nothing`() = runTest {
        val p = port().also { it.allowed = false }
        val c = loaded(p).first
        c.tap(0, 100f, 110f)
        assertTrue(c.restricted)
        assertNull("no field becomes active", c.active)
        assertFalse(c.editing)
        assertTrue(p.sets.isEmpty())
        c.dismissRestricted()
        assertFalse(c.restricted)
    }

    @Test fun `the restriction is read when the form is loaded, and Fill in obeys it too`() = runTest {
        val p = port().also { it.allowed = false }
        val (c, _) = loaded(p)
        assertEquals(false, c.fillAllowed)
        c.fillIn()
        assertTrue(c.restricted)
        assertNull(c.active)
    }

    @Test fun `until the file has said, a field cannot be filled and no reason is shown, and a tap asks again`() = runTest {
        val p = port().also { it.askFails = 2 } // the answer at load fails, and the first tap's too
        val (c, _) = loaded(p)
        assertNull("not known", c.fillAllowed)
        c.tap(0, 100f, 110f)
        assertNull("a failed answer counts as no: nothing is active", c.active)
        assertFalse("and no reason is shown for a restriction the file may not have", c.restricted)
        assertNull(c.message)
        assertEquals("the file was asked at load and again by the tap", 2, p.asked)
        c.tap(0, 100f, 110f)
        assertEquals("the third answer comes: filling is allowed", true, c.fillAllowed)
        assertEquals("name", c.active?.value)
    }

    @Test fun `an answer that says no is asked again on the next tap, because the file can change`() = runTest {
        val p = port().also { it.allowed = false }
        val c = loaded(p).first
        c.tap(0, 100f, 110f)
        assertTrue(c.restricted)
        c.dismissRestricted()
        p.allowed = true
        c.tap(0, 100f, 110f)
        assertFalse(c.restricted)
        assertEquals("name", c.active?.value)
    }

    @Test fun `earlier changes held back say 04's words, not that the field cannot be changed, and fill nothing`() = runTest {
        val (c, p) = loaded()
        p.heldBack = true
        p.readOnly = true // a held-back file is read-only too
        c.tap(0, 100f, 110f)
        assertEquals(FormMessage.HeldBack, c.message)
        assertNull(c.active)
        assertFalse(c.restricted)
        p.allowed = false
        c.tap(0, 100f, 110f)
        assertEquals("the held-back case comes before the author's restriction (04)", FormMessage.HeldBack, c.message)
        assertFalse(c.restricted)
    }

    @Test fun `a tap on a field tells the screen first, so a text selection closes, also when D-12 shows, and a tap elsewhere does not`() = runTest {
        val (c, p) = loaded()
        var told = 0
        c.onFieldTapped = { told++ }
        c.tap(0, 100f, 110f)
        assertEquals(1, told)
        assertEquals("name", c.active?.value)
        c.tap(0, 400f, 600f) // nowhere: the filling ends
        assertEquals(1, told)
        p.allowed = false
        c.tap(0, 100f, 140f)
        assertEquals("a restricted field was tapped too", 2, told)
    }

    // ---------------------------------------------------------------- the one-time notices (F-50, cycle 70)

    @Test fun `the Adobe and scripts notices are remembered for the document and do not come back when it is opened again`() = runTest {
        val p = FakePort(mapOf(0 to listOf(name)), FormInfo(true, XfaKind.Hybrid, hasScripts = true))
        val (c, _) = loaded(p)
        assertEquals(FormNotice.XfaHybrid, c.noticeNow(false))
        c.closeNotice(FormNotice.XfaHybrid)
        assertEquals(FormNotice.ScriptsNotRun, c.noticeNow(false))
        c.closeNotice(FormNotice.ScriptsNotRun)
        assertEquals(setOf(FormNotice.XfaHybrid, FormNotice.ScriptsNotRun), p.remembered)
        val again = loaded(p).first // the same file opened again, also after a restart
        assertNull("neither comes back", again.noticeNow(false))
    }

    @Test fun `the pure XFA notice is not remembered and shows at every open`() = runTest {
        val p = FakePort(emptyMap(), FormInfo(false, XfaKind.Pure))
        val (c, _) = loaded(p)
        assertEquals(FormNotice.XfaPure, c.noticeNow(false))
        c.closeNotice(FormNotice.XfaPure)
        assertNull("closed for this open", c.noticeNow(false))
        assertTrue("nothing was written for it", p.remembered.isEmpty())
        assertEquals("the next open shows it again", FormNotice.XfaPure, loaded(p).first.noticeNow(false))
    }

    @Test fun `a notice remembered for another document does not hide this one, and a record that cannot be read or written only brings the notice again`() = runTest {
        val other = FakePort(mapOf(0 to listOf(name)), FormInfo(true, XfaKind.Hybrid))
        loaded(other).first.closeNotice(FormNotice.XfaHybrid)
        val mine = FakePort(mapOf(0 to listOf(name)), FormInfo(true, XfaKind.Hybrid)) // its own memory
        assertEquals(FormNotice.XfaHybrid, loaded(mine).first.noticeNow(false))
        mine.remembered += FormNotice.XfaHybrid
        mine.memoryBroken = true
        assertEquals("the record cannot be read: never shown, the notice comes", FormNotice.XfaHybrid, loaded(mine).first.noticeNow(false))
        val (c, _) = loaded(mine)
        c.closeNotice(FormNotice.XfaHybrid) // cannot be written: nothing fails
        assertNull("closed for this open", c.noticeNow(false))
    }

    // ---------------------------------------------------------------- a field with boxes on two pages (K23)

    private val towns = FormField(
        FormFieldId("towns"), 1, FormFieldKind.List, "Towns", listOf(w(130f)), "", options = listOf(FieldOption("Valjevo", "Valjevo"), FieldOption("Šabac", "Šabac")), multiSelect = true,
    )
    private val note = FormField(FormFieldId("note"), 2, FormFieldKind.Text, "Note", listOf(w(100f)), "")

    /** "towns" has a box on the second page and one on the third; the engine lists it once for each, with the same id. */
    private fun twoBoxes() = FakePort(mapOf(0 to listOf(name), 1 to listOf(town, towns), 2 to listOf(towns.copy(page = 2), note)))

    private fun FormsController.townsOn(page: Int) = fieldsOf(page).first { it.id.value == "towns" }.value

    @Test fun `a field with boxes on two pages is counted once, empty or filled`() = runTest {
        val (c, _) = loaded(twoBoxes())
        assertEquals(4, c.total)
        c.tap(1, 100f, 140f)
        c.choose("Šabac")
        assertEquals(1, c.filled)
    }

    @Test fun `Next and Previous step to a field with two boxes once, at its first box, and never loop`() = runTest {
        val (c, _) = loaded(twoBoxes())
        suspend fun walk(step: suspend () -> Unit): List<String> {
            val reached = ArrayList<String>()
            repeat(10) {
                val before = c.active
                step()
                if (c.active == before) return reached
                reached += "${c.active!!.value}@${c.activeField!!.page}"
            }
            return reached
        }
        assertEquals(listOf("name@0", "town@1", "towns@1", "note@2"), walk { c.next() })
        c.done()
        assertEquals(listOf("note@2", "towns@1", "town@1", "name@0"), walk { c.previous() })
    }

    @Test fun `a tap on the second box stays at that box, and Next goes on from the field's place in the order`() = runTest {
        val (c, _) = loaded(twoBoxes())
        val asked = ArrayList<Int>()
        c.reveal = { page, _ -> asked += page }
        c.tap(2, 100f, 140f)
        assertEquals("the field being filled in is at the box that was tapped", 2, c.activeField!!.page)
        assertEquals(listOf(2), asked)
        assertEquals(FormBarState("Towns", 3, 4), c.barState())
        c.next()
        assertEquals("note", c.active?.value)
        c.previous()
        assertEquals("towns", c.active?.value)
        assertEquals("the bar comes to the field at its first box", 1, c.activeField!!.page)
    }

    @Test fun `an entry made at one box is what the field holds at the other`() = runTest {
        val (c, _) = loaded(twoBoxes())
        c.tap(2, 100f, 140f)
        c.choose("Valjevo")
        assertEquals(listOf("Valjevo", "Valjevo"), listOf(c.townsOn(1), c.townsOn(2)))
    }

    /** K27: the engine draws every box of the field, so the entry names the other pages that hold one (the session draws them again, and again at undo and redo). */
    @Test fun `an entry names the other pages that hold a box of the field, and none for a field with one box`() = runTest {
        val (c, p) = loaded(twoBoxes())
        c.tap(2, 100f, 140f)
        c.choose("Valjevo")
        assertEquals("made at the third page's box: the second page is the other", listOf(listOf(1)), p.alsoOn)
        c.tap(1, 100f, 140f)
        c.choose("Čačak")
        assertEquals("made at the second page's box: the third page is the other", listOf(listOf(1), listOf(2)), p.alsoOn)
        c.tap(0, 100f, 110f)
        c.choose("Ćuprija")
        assertEquals("a field with one box has no other page", listOf(listOf(1), listOf(2), emptyList<Int>()), p.alsoOn)
    }

    /** K29: D-03's Restore opens the document again with the held changes put in; the page revisions start over, so only a new document number tells the controller to read everything again. */
    @Test fun `a document opened again with other content is read again, so the count, the editor text and a check box follow it`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded()
        val job = launch { c.followDocument() }
        assertEquals(0, c.filled)
        p.holds(name.id, "Pirot") // the held changes are put into the document: the controller has not read them
        p.holds(agree.id, "Yes")
        p.holds(country.id, "DE")
        p.documentNumber.value = 2
        assertEquals("the bar counts them", 3, c.filled)
        c.tap(0, 100f, 110f)
        assertEquals("the editor starts from the restored text", "Pirot", c.draft)
        c.done()
        c.tap(0, 100f, 170f)
        assertEquals("a tap on the ticked box unticks it", listOf("agree=Off"), p.sets)
        job.cancel()
    }

    /** K29 round 2: a discard (or any open again) takes the text away while its editor is open; Done must not make the old text an entry again. */
    @Test fun `an editor open when the document is read again is closed, and Done afterwards makes no entry`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Pirot"), code), 1 to listOf(town))))
        val job = launch { c.followDocument() }
        c.tap(0, 100f, 110f)
        assertTrue(c.editing)
        assertEquals("Pirot", c.draft)
        assertEquals(1, c.filled)
        p.holds(name.id, "") // Discard: the document does not hold the text any more
        p.documentNumber.value = 2
        assertFalse("the editor is gone", c.editing)
        assertNull("nobody is being filled in", c.active)
        assertEquals("the bar counts the new values", 0, c.filled)
        c.done()
        c.commit()
        assertEquals("no entry was made", emptyList<String>(), p.sets)
        assertEquals("", c.fieldsOf(0).first { it.id == name.id }.value)
        job.cancel()
    }

    @Test fun `a list or drop-down sheet open when the document is read again is closed and no entry follows`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(name, country.copy(value = "RS")), 1 to listOf(town))))
        val job = launch { c.followDocument() }
        c.tap(0, 100f, 260f)
        assertTrue(c.sheetOpen)
        p.holds(country.id, "")
        p.documentNumber.value = 2
        assertFalse("the sheet is gone", c.sheetOpen)
        assertNull(c.active)
        c.done()
        c.commit()
        assertEquals(emptyList<String>(), p.sets)
        assertEquals("", c.fieldsOf(0).first { it.id == country.id }.value)
        job.cancel()
    }

    // K29's follow-ups: the other ways the document changes under the form. At the controller they are one event (the document's number moves and the fields are another set), so each test sets up what
    // that way really leaves behind, and asks the same four things: the bar's count, the editor's text, the draft, and that no stale entry comes back. (That each of them really moves the number is
    // proved in the session's own tests.)

    /** The session opened the document again, and it now holds [after]: the fields are those and the number moves. */
    private fun FakePort.documentBecomes(after: Map<Int, List<FormField>>) {
        fields = after
        documentNumber.value += 1
    }

    @Test fun `Restore as a copy puts the held changes in - the count, the editor's text and a check box come from them, no entry is made`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded()
        val job = launch { c.followDocument() }
        assertEquals(0, c.filled)
        p.documentBecomes(mapOf(0 to listOf(name.copy(value = "Pirot"), code, agree.copy(value = "Yes"), colour, country.copy(value = "DE"), ref), 1 to listOf(town.copy(value = "Tisa"))))
        assertEquals(4, c.filled)
        c.tap(1, 100f, 110f)
        assertEquals("the editor of a text field starts from what was restored", "Tisa", c.draft)
        c.done()
        c.tap(0, 100f, 170f)
        assertEquals("a tap on the box is judged from the restored state: it unticks", listOf("agree=Off"), p.sets)
        job.cancel()
    }

    @Test fun `D-03's Discard of held changes leaves the document as it was - the count and the editor's text stay, nothing is entered`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Čačak"), code), 1 to listOf(town))))
        val job = launch { c.followDocument() }
        p.documentNumber.value = 2 // the same document, opened again after the draft was dropped
        assertEquals(1, c.filled)
        c.tap(0, 100f, 110f)
        assertEquals("Čačak", c.draft)
        c.done()
        assertEquals(emptyList<String>(), p.sets)
        job.cancel()
    }

    @Test fun `a file changed elsewhere and reopened (D-03's Discard in the changed form) - an editor on a field that is gone closes, the count and the pages are the new file's`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Pirot"), code), 1 to listOf(town.copy(value = "Šabac")))))
        val job = launch { c.followDocument() }
        c.tap(0, 100f, 110f)
        assertTrue(c.editing)
        assertEquals(2, c.filled)
        p.documentBecomes(mapOf(0 to listOf(code), 1 to emptyList())) // the other app's version: the field and the whole page's form are gone
        assertFalse("the editor of the field that is gone is closed", c.editing)
        assertNull(c.active)
        assertEquals("the count is the new file's", 0, c.filled)
        assertEquals(1, c.total)
        assertTrue("a page with no field has none left", c.fieldsOf(1).isEmpty())
        c.done()
        c.commit()
        assertEquals("nothing is asked of the engine for a field that is not there", emptyList<String>(), p.sets)
        assertNull("and no message about a refused entry", c.message)
        job.cancel()
    }

    @Test fun `the old version put back after a failed save - the editor with text typed closes, and neither the typed text nor the saved text comes back`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(name.copy(value = "Pirot"), code, agree.copy(value = "Yes")), 1 to listOf(town))))
        val job = launch { c.followDocument() }
        c.tap(0, 100f, 110f)
        c.typed("Pirot Nova") // typed, not yet made an entry
        assertEquals(2, c.filled)
        p.documentBecomes(mapOf(0 to listOf(name, code, agree), 1 to listOf(town))) // the old version: nothing filled in
        assertFalse(c.editing)
        assertEquals("", c.draft)
        assertEquals("the bar counts the old version", 0, c.filled)
        c.done()
        assertEquals("the typed text is not made an entry in the old version", emptyList<String>(), p.sets)
        assertEquals("", c.fieldsOf(0).first { it.id == name.id }.value)
        c.tap(0, 100f, 170f)
        assertEquals("the check box is judged from the old version: it ticks", listOf("agree=Yes"), p.sets)
        job.cancel()
    }

    @Test fun `the first document number reads nothing again, and neither does the same number`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded()
        val reads = p.fieldReads
        val job = launch { c.followDocument() }
        assertEquals("the number the controller starts with is the document it just read", reads, p.fieldReads)
        p.documentNumber.value = 1
        assertEquals(reads, p.fieldReads)
        p.documentNumber.value = 2
        assertTrue("a new number reads the pages again", p.fieldReads > reads)
        job.cancel()
    }

    @Test fun `a field changed under it, seen on one of its pages, is read again on every page that shows it`() = runTest(UnconfinedTestDispatcher()) {
        val (c, p) = loaded(twoBoxes())
        val revisions = MutableStateFlow(mapOf(2 to 1))
        val job = launch { c.follow(revisions) }
        p.holds(FormFieldId("towns"), "Šabac") // an undo of a pick made on the third page: only that page is drawn again
        revisions.value = mapOf(2 to 2)
        assertEquals(listOf("Šabac", "Šabac"), listOf(c.townsOn(1), c.townsOn(2)))
        job.cancel()
    }

    @Test fun `a radio group with a button on each of two pages offers both, sets either from the bar and is filled`() = runTest {
        val first = FormField(FormFieldId("size"), 0, FormFieldKind.Radio, "Size", listOf(w(100f, "small")), FormFields.OFF)
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(first), 1 to listOf(first.copy(page = 1, widgets = listOf(w(100f, "large")))))))
        c.next()
        assertTrue(c.sheetOpen)
        assertEquals(listOf("small", "large"), c.sheetField()!!.options.map { it.value })
        c.choose("large")
        assertEquals(listOf("size=large"), p.sets)
        assertEquals("large", c.sheetField()!!.value)
        assertEquals(1, c.filled)
        assertEquals(1, c.total)
    }

    @Test fun `a check box with a box on each of two pages is switched from what the box the person is at shows`() = runTest {
        // the second page's box is still ticked: the engine changes the boxes of the page it is asked on
        val first = FormField(FormFieldId("copy"), 0, FormFieldKind.CheckBox, "Send a copy", listOf(w(100f, "Yes")), FormFields.OFF)
        val (c, p) = loaded(FakePort(mapOf(0 to listOf(first), 1 to listOf(first.copy(page = 1, value = "Yes")))))
        c.next()
        assertEquals(FormFields.OFF, c.activeField!!.value)
        c.toggleActiveCheckBox()
        assertEquals(listOf("copy=Yes"), p.sets)
    }

    // ---------------------------------------------------------------- hit-testing

    @Test fun `a tap inside a field beats one near, near counts within eight points and the closest wins`() {
        val fields = listOf(name, code) // 100..120 and 130..150
        assertEquals("name", FormGeometry.fieldAt(fields, 100f, 110f)!!.field.id.value)
        assertEquals("code", FormGeometry.fieldAt(fields, 100f, 140f)!!.field.id.value)
        assertEquals("between the two, nearer the name", "name", FormGeometry.fieldAt(fields, 100f, 123f)!!.field.id.value)
        assertEquals("nearer the code", "code", FormGeometry.fieldAt(fields, 100f, 127f)!!.field.id.value)
        assertNull("too far from every field", FormGeometry.fieldAt(fields, 100f, 300f))
        assertNull(FormGeometry.fieldAt(fields, 10f, 110f))
    }

    @Test fun `the tap on a radio group says which button`() {
        val hit = FormGeometry.fieldAt(listOf(colour), 100f, 230f)!!
        assertEquals(1, hit.widgetIndex)
        assertEquals(0, FormGeometry.fieldAt(listOf(colour), 100f, 200f)!!.widgetIndex)
    }
}
