// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.FormInfo
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.XfaKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** F-50 and F-45 (WO-21): a form entry is an edit like any other: journaled, undone, redone, replayed, and refused when the engine refuses it. Place names only. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionFormsTest {
    private val name = FormFieldId("fullName")
    private val agree = FormFieldId("agree")
    private val colour = FormFieldId("colour")
    private val country = FormFieldId("country")
    private val five = FormFieldId("code")

    private fun w(top: Float, v: String = "") = FieldWidget(PageRect(50f, top, 250f, top + 20f), v)

    private val template = listOf(
        FormField(name, 0, FormFieldKind.Text, "Full name", listOf(w(100f)), ""),
        FormField(agree, 0, FormFieldKind.CheckBox, "I agree", listOf(w(130f, "Yes")), FormFields.OFF),
        FormField(colour, 0, FormFieldKind.Radio, "Colour", listOf(w(160f, "red"), w(190f, "green"), w(220f, "blue")), FormFields.OFF),
        FormField(country, 0, FormFieldKind.DropDown, "Country", listOf(w(250f)), "", options = listOf(FieldOption("RS", "Serbia"), FieldOption("DE", "Germany"), FieldOption("JP", "Japan"))),
        FormField(five, 1, FormFieldKind.Text, "Code", listOf(w(100f)), "", maxLength = 5),
    )

    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger = FakeLedger()) =
        DocumentSession(DocumentId("doc-forms"), engine, this, null, retryDelayMillis = 10, edits = ledger).also { it.reloadHook = EngineReplay(engine) }

    private fun engine() = FakeEngine(pages = 2).also { it.formTemplate = template }

    private suspend fun DocumentSession.valueOf(page: Int, id: FormFieldId) = formFields(page).first { it.id == id }.value

    @Test fun `an engine that cannot say what the author allows does not allow filling in (fail closed), and one that says yes does`() = runTest {
        val missing = engine().also { it.fillFormsAllowedMissing = true }
        val s = session(missing)
        s.open(noFile, null)
        assertFalse("no answer from the engine: not allowed", s.fillFormsAllowed())
        s.close()
        val yes = session(engine())
        yes.open(noFile, null)
        assertTrue(yes.fillFormsAllowed())
        yes.close()
    }

    @Test fun `a text entry is journaled with what the field held, and undo and redo move it`() = runTest {
        val e = engine()
        val l = FakeLedger()
        val s = session(e, l)
        s.open(noFile, null)
        val entry = s.setField(0, name, "Čačak Ćuprija")!!
        assertEquals(EditOp.SetField(0, name, "", "Čačak Ćuprija"), entry.op)
        assertEquals("Čačak Ćuprija", s.valueOf(0, name))
        assertTrue(s.canUndo.value)
        val undone = s.undo()!!
        assertEquals("undo is the same entry the other way", EditOp.SetField(0, name, "Čačak Ćuprija", ""), undone.op)
        assertEquals("", s.valueOf(0, name))
        assertTrue(s.canRedo.value)
        s.redo()
        assertEquals("Čačak Ćuprija", s.valueOf(0, name))
        assertEquals("the journal holds the entry, its undo and its redo", 3, runBlocking { l.entriesAfterBase() }.size)
        s.close()
    }

    /** K27: the engine draws every box of a field, so the pages that hold its other boxes are drawn again after the entry, its undo and its redo (they kept the old picture). */
    @Test fun `an entry in a field with a box on another page draws that page again, and so do its undo and its redo`() = runTest {
        val s = session(engine())
        s.open(noFile, null)
        assertEquals(emptyMap<Int, Int>(), s.pageRevisions.value)
        s.setField(0, agree, "Yes", alsoOn = listOf(1))
        assertEquals("the page of the entry and the other page, once each", mapOf(0 to 1, 1 to 1), s.pageRevisions.value)
        s.undo()
        assertEquals("the undo draws both again", mapOf(0 to 2, 1 to 2), s.pageRevisions.value)
        s.redo()
        assertEquals("the redo draws both again", mapOf(0 to 3, 1 to 3), s.pageRevisions.value)
        s.close()
    }

    /** K29's follow-ups: a Discard of the entries of an open, editable document reopens it from its base, and the forms (which follow the revision) read the fields again. */
    @Test fun `a discard of the unsaved entries of an editable document gives it a new revision`() = runTest {
        val s = session(engine())
        s.open(noFile, null)
        s.setField(0, name, "Šabac")
        val before = s.revision.value
        s.discardUnsaved()
        assertTrue("a new revision while open", s.revision.value > before && s.state.value is SessionState.Open)
        s.close()
    }

    @Test fun `an entry in a field with one box draws only its own page, and the same page named twice is drawn once`() = runTest {
        val s = session(engine())
        s.open(noFile, null)
        s.setField(0, name, "Šabac")
        assertEquals(mapOf(0 to 1), s.pageRevisions.value)
        val entry = s.setField(0, agree, "Yes", alsoOn = listOf(0, 1, 1))!!
        assertEquals("its own page and a repeated page are dropped from the list", EditOp.SetField(0, agree, FormFields.OFF, "Yes", listOf(1)), entry.op)
        assertEquals(mapOf(0 to 2, 1 to 1), s.pageRevisions.value)
        s.close()
    }

    @Test fun `a check box, a radio group and a choice are entries too, and undo steps back through them in order`() = runTest {
        val e = engine()
        val s = session(e)
        s.open(noFile, null)
        s.setField(0, agree, "Yes")
        s.setField(0, colour, "green")
        s.setField(0, colour, "blue") // from green: a change of the same group
        s.setField(0, country, "JP")
        assertEquals(listOf("Yes", "blue", "JP"), listOf(s.valueOf(0, agree), s.valueOf(0, colour), s.valueOf(0, country)))
        s.undo()
        assertEquals("", s.valueOf(0, country))
        s.undo()
        assertEquals("the radio group went back to the earlier choice, not to nothing", "green", s.valueOf(0, colour))
        s.undo()
        assertEquals(FormFields.OFF, s.valueOf(0, colour))
        s.undo()
        assertEquals(FormFields.OFF, s.valueOf(0, agree))
        assertFalse(s.canUndo.value)
        s.close()
    }

    @Test fun `an entry that changes nothing is not journaled and not undoable`() = runTest {
        val e = engine()
        val l = FakeLedger()
        val s = session(e, l)
        s.open(noFile, null)
        assertNull(s.setField(0, name, ""))
        s.setField(0, name, "Nis")
        assertNull("the same value again changes nothing", s.setField(0, name, "Nis"))
        assertEquals(1, runBlocking { l.entriesAfterBase() }.size)
        s.close()
    }

    @Test fun `an entry the engine refuses changes nothing and is not journaled or put in the history`() = runTest {
        val e = engine()
        val l = FakeLedger()
        val s = session(e, l)
        s.open(noFile, null)
        assertThrows(IOException::class.java) { runBlocking { s.setField(1, five, "Valjevo") } } // 7 letters, the field holds 5
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, country, "Atlantis") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("nobody"), "x") } }
        assertEquals("", s.valueOf(1, five))
        assertFalse(s.canUndo.value)
        assertEquals(0, runBlocking { l.entriesAfterBase() }.size)
        s.close()
    }

    @Test fun `what fits is what is entered, five of seven characters, and the message is ready`() = runTest {
        val e = engine()
        val s = session(e)
        s.open(noFile, null)
        val fitted = FormFields.fit("Valjevo", maxLength = 5)
        assertTrue(fitted.cut)
        s.setField(1, five, fitted.text)
        assertEquals("Valje", s.valueOf(1, five))
        assertEquals("This field is full: it holds up to 5 characters.", FormFields.fullMessage(5))
        s.close()
    }

    @Test fun `entries replay after the engine dies, in order, and undo still works afterwards`() = runTest {
        val e = engine()
        val l = FakeLedger()
        val s = session(e, l)
        s.open(noFile, null)
        s.setField(0, name, "Sabac")
        s.setField(0, agree, "Yes")
        s.setField(0, name, "Sabac Zabalj")
        e.emitDied() // the session reopens the document and replays the journal into it
        assertEquals("Sabac Zabalj", s.valueOf(0, name))
        assertEquals("Yes", s.valueOf(0, agree))
        s.undo()
        assertEquals("Sabac", s.valueOf(0, name))
        s.close()
    }

    @Test fun `the document says what it has, an AcroForm and its XFA kind`() = runTest {
        val e = engine()
        e.formInfoOfDocuments = FormInfo(hasAcroForm = true, xfa = XfaKind.Hybrid)
        val s = session(e)
        s.open(noFile, null)
        assertEquals(FormInfo(true, XfaKind.Hybrid), s.formInfo())
        s.close()
    }
}
