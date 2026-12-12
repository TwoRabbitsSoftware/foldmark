// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.model.opposite
import com.tworabbitssoftware.foldmark.core.model.pages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** WO-17: every edit operation survives the journal file exactly, and a line that is not a whole operation is dropped like any damaged line. */
class EditOpJournalTest {
    @get:Rule val folder = TemporaryFolder()

    private val doc = DocumentId("Šabac")
    private val quad = Quad(1.5f, 2.25f, 30.125f, 2.25f, 1.5f, 14.75f, 30.125f, 14.75f)
    private val id = AnnotationId("fm-0a1b-2c3d")
    private val strokes = listOf(listOf(InkPoint(1.5f, 2f), InkPoint(3.25f, -4f), InkPoint(1e-3f, 100.5f)), listOf(InkPoint(9f, 9f)))

    private var folders = 0
    private var current: File? = null

    private fun ledger() = FileEditLedger(doc, current ?: File(folder.root, "doc"), clock = { 7L })

    private fun roundTrip(vararg ops: EditOp) = runBlocking {
        current = File(folder.root, "doc-${folders++}") // a fresh journal for each round trip
        val l = ledger()
        ops.forEach { l.append(it) }
        // a new object over the same files: what a restart sees
        assertEquals(ops.toList(), ledger().entriesAfterBase().map { it.op })
    }

    @Test fun `the M1 highlight, a markup of each kind, and ink go through the file`() {
        roundTrip(
            EditOp.AddHighlight(2, listOf(quad, quad), 0xFFFFFF00.toInt()),
            EditOp.AddMarkup(0, MarkupKind.Highlight, listOf(quad), 0x66FFEB3B, 0.4f, id),
            EditOp.AddMarkup(1, MarkupKind.Underline, listOf(quad, quad), 0xFFFF0000.toInt(), 1f, AnnotationId("fm-2")),
            EditOp.AddMarkup(1, MarkupKind.StrikeOut, listOf(quad), 0xFF00FF00.toInt(), 1f, AnnotationId("fm-3")),
            EditOp.AddMarkup(1, MarkupKind.Squiggly, listOf(quad), 0xFF0000FF.toInt(), 0.75f, AnnotationId("fm-4")),
            EditOp.AddInk(3, strokes, 0xFF000000.toInt(), 2.5f, 1f, AnnotationId("fm-5")),
        )
    }

    @Test fun `the time a mark was made goes through the file for a highlight, a markup and ink, and a line of an older journal reads with none`() {
        roundTrip(
            EditOp.AddHighlight(2, listOf(quad), 0xFFFFFF00.toInt(), 1_700_000_000_123L),
            EditOp.AddMarkup(1, MarkupKind.Underline, listOf(quad), 0xFFFF0000.toInt(), 1f, AnnotationId("fm-2"), 1_700_000_000_456L),
            EditOp.AddInk(3, strokes, 0xFF000000.toInt(), 2.5f, 1f, AnnotationId("fm-5"), 1_700_000_000_789L),
        )
        // the line a version before this one wrote: seven fields, no time
        val older = EditOpCodec.fromFields(listOf("M", "1", "1", "-65536", "1.0", "fm-2", "10.0,20.0,60.0,20.0,10.0,32.0,60.0,32.0"))
        assertEquals(0L, (older as EditOp.AddMarkup).createdAtMillis)
        val oldHighlight = EditOpCodec.fromFields(listOf("H", "2", "-256", "10.0,20.0,60.0,20.0,10.0,32.0,60.0,32.0"))
        assertEquals(0L, (oldHighlight as EditOp.AddHighlight).createdAtMillis)
    }

    @Test fun `a delete and a restore of our annotation and of another app's go through the file with the object and the place`() {
        roundTrip(
            EditOp.DeleteAnnotation(0, id, 57, 4),
            EditOp.RestoreAnnotation(0, id, 57, 4),
            EditOp.DeleteAnnotation(3, AnnotationId.ofObject(31), 31, 0),
            EditOp.RestoreAnnotation(3, AnnotationId.ofObject(31), 31, 12),
        )
    }

    @Test fun `a move, a resize and a recolour go through the file`() {
        roundTrip(
            EditOp.MoveAnnotation(2, id, 12.5f, -7.25f),
            EditOp.ResizeAnnotation(2, id, PageRect(0f, 0f, 10f, 10f), PageRect(-3f, 4.5f, 30f, 20f)),
            EditOp.RecolourAnnotation(2, id, 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(), 0.4f, 0.8f),
        )
    }

    @Test fun `an older journal with only highlights still reads`() {
        val dir = File(folder.root, "doc").apply { mkdirs() }
        val l = ledger()
        runBlocking { l.append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        // the line of the M1 highlight is unchanged: seq, time, H, page, colour, quads
        val line = File(dir, "journal").readLines().single()
        assertEquals(listOf("1", "7", "H", "0", 0xFFFFFF00.toInt().toString(), "1.5,2.25,30.125,2.25,1.5,14.75,30.125,14.75"), line.split('\t').dropLast(1))
    }

    @Test fun `fields that are not a whole operation give none`() {
        for (fields in listOf(
            listOf("V", "1", "fm-a", "1.0"), // too short
            listOf("V", "1", "fm-a", "x", "2"), // not a number
            listOf("V", "1", "a;b", "1", "2"), // an id the journal cannot hold
            listOf("M", "1", "9", "0", "1.0", "fm-a", "1,2,3,4,5,6,7,8"), // a kind that does not exist
            listOf("M", "1", "0", "0", "1.0", "fm-a", "1,2,3"), // a cut quad
            listOf("I", "1", "0", "1", "1", "fm-a", "1,2;3|"), // an empty stroke and a cut point
            listOf("R", "1", "fm-a", "1,2,3", "1,2,3,4"), // a cut rectangle
            listOf("D", "1", "fm-a", "57"), // a delete with no place
            listOf("P", "1", "fm-a", "x", "4"), // a restore with an object number that is not a number
            listOf("D", "1", "fm-a", "57", "4", "an old field"), // the old delete line, which carried a snapshot
            listOf("Q", "1"), // an unknown tag
            emptyList(),
        )) {
            assertNull("$fields", EditOpCodec.fromFields(fields))
        }
    }

    /** WO-22: a typed signature's line holds its name in hex, so a tab, a line break or a separator in it cannot break the line. */
    @Test fun `a typed signature goes through the file whatever its text holds`() {
        val rect = PageRect(10f, 20.5f, 190f, 80f)
        roundTrip(
            EditOp.AddTypedSignature(0, rect, "Čačak Ćuprija", TypeStyle.Caveat, 0xFF1E3A8A.toInt(), AnnotationId("fm-t1")),
            EditOp.AddTypedSignature(2, rect, "tab\there\nline;pipe|comma,Да", TypeStyle.DancingScript, 0xFF000000.toInt(), AnnotationId("fm-t2")),
            EditOp.AddTypedSignature(1, rect, "😀 丽江", TypeStyle.HomemadeApple, 0xFF000000.toInt(), AnnotationId("fm-t3")),
        )
    }

    /** NIT-2 of the full review: the hex of a name does not follow the phone's language (a default locale with its own digits would write them). */
    @Test fun `a typed signature line is the same under any default locale`() {
        val before = java.util.Locale.getDefault()
        try {
            val op = EditOp.AddTypedSignature(0, PageRect(1f, 2f, 3f, 4f), "\u010Ca\u010Dak \u0160abac", TypeStyle.Caveat, 0xFF000000.toInt(), AnnotationId("fm-loc"))
            val reference = EditOpCodec.tagAndFields(op)
            for (tag in listOf("ar-EG", "fa-IR", "hi-IN-u-nu-deva", "th-TH-u-nu-thai", "tr-TR")) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag))
                assertEquals(tag, reference, EditOpCodec.tagAndFields(op))
                assertTrue(tag, EditOpCodec.tagAndFields(op).last().all { it in '0'..'9' || it in 'a'..'f' })
            }
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun `a typed signature line that is cut or has no known style is not an operation`() {
        for (fields in listOf(
            listOf("T", "0", "1,2,3,4", "-16777216", "caveat", "fm-t"), // no text
            listOf("T", "0", "1,2,3,4", "-16777216", "comic_sans", "fm-t", "41"), // a style we do not have
            listOf("T", "0", "1,2,3,4", "-16777216", "caveat", "fm-t", "4"), // an odd number of hex digits
            listOf("T", "0", "1,2,3", "-16777216", "caveat", "fm-t", "41"), // a rectangle with three numbers
        )) {
            assertNull("$fields", EditOpCodec.fromFields(fields))
        }
    }

    @Test fun `ink points keep their pressure, and a point with none stays without`() {
        roundTrip(EditOp.AddInk(0, listOf(listOf(InkPoint(1f, 2f, 0.25f), InkPoint(3f, 4f), InkPoint(5f, 6f, 1f)), listOf(InkPoint(7f, 8f, 0f))), 0xFF000000.toInt(), 2f, 1f, AnnotationId("fm-p")))
    }

    private fun checksum(text: String) = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(4).joinToString("") { "%02x".format(it) }

    /** A whole line, as the ledger writes one: [body] then the checksum of it. */
    private fun wholeLine(body: String) = body + "\t" + checksum(body)

    @Test fun `a whole line with a right checksum that it cannot decode is kept, not dropped, and survives a rewrite of the journal`() = runBlocking {
        current = File(folder.root, "doc-keep").also { it.mkdirs() }
        val l = ledger()
        l.append(EditOp.MoveAnnotation(0, id, 1f, 2f))
        val journal = File(current!!, "journal")
        val unknown = wholeLine("2\t7\tZ\twhat a newer version wrote")
        journal.appendText(unknown + "\n")
        journal.appendText("3\t7\tV\t0\tfm-a\t1") // a line cut short by a kill: no newline, no checksum
        val entries = ledger().entriesAfterBase()
        assertEquals(listOf(1L, 2L), entries.map { it.seq })
        assertEquals(EditOp.Unreadable("2\t7\tZ\twhat a newer version wrote"), entries[1].op)
        // the cut line made the journal be rewritten: the whole line is still in it, byte for byte, and the cut one is gone
        val lines = journal.readLines()
        assertTrue("the unreadable line is still there: $lines", unknown in lines)
        assertEquals(2, lines.size)
        assertEquals("a second reading gives the same", entries.map { it.op }, ledger().entriesAfterBase().map { it.op })
    }

    @Test fun `a right checksum on a known tag with a field that does not parse is kept as unreadable`() = runBlocking {
        current = File(folder.root, "doc-bad-field").also { it.mkdirs() }
        File(current!!, "journal").writeText(wholeLine("1\t7\tV\t0\tfm-a\tnot-a-number\t2") + "\n")
        val entry = ledger().entriesAfterBase().single()
        assertEquals(1L, entry.seq)
        assertTrue(entry.op is EditOp.Unreadable)
    }

    @Test fun `a line whose checksum is wrong is a cut line and is dropped`() = runBlocking {
        current = File(folder.root, "doc-cut").also { it.mkdirs() }
        File(current!!, "journal").writeText("1\t7\tV\t0\tfm-a\t1\t2\t00000000\n")
        assertEquals(emptyList<EditOp>(), ledger().entriesAfterBase().map { it.op })
    }

    @Test fun `a damaged line of the new kind is dropped and the lines before it are kept`() = runBlocking {
        val l = ledger()
        l.append(EditOp.MoveAnnotation(0, id, 1f, 2f))
        l.append(EditOp.MoveAnnotation(0, id, 3f, 4f))
        val file = File(folder.root, "doc/journal")
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf(bytes.size - 9)) // the last line cut short
        assertEquals(listOf(EditOp.MoveAnnotation(0, id, 1f, 2f)), ledger().entriesAfterBase().map { it.op })
    }

    /** WO-21 (F-50): a form entry goes through the file with the field's name and both values, **empty ones, tabs, line breaks and letters outside ASCII included**. */
    @Test fun `form entries go through the file, with empty values, tabs, line breaks and our letters`() {
        val f = com.tworabbitssoftware.foldmark.core.model.FormFieldId::class
        roundTrip(
            EditOp.SetField(0, com.tworabbitssoftware.foldmark.core.model.FormFieldId("fullName"), "", "Čačak Ćuprija Đurđevdan Šabac Žabalj"),
            EditOp.SetField(1, com.tworabbitssoftware.foldmark.core.model.FormFieldId("comments"), "first\tline\nsecond line", ""),
            EditOp.SetField(2, com.tworabbitssoftware.foldmark.core.model.FormFieldId("form1[0].page 2.Име и презиме"), "Off", "Yes"),
            EditOp.SetField(2, com.tworabbitssoftware.foldmark.core.model.FormFieldId("list"), "a\u001Fb", "~"),
        )
        assertTrue(f.simpleName == "FormFieldId")
    }

    /** K27: the other pages of a field go through the file as an optional last field; a line of an older journal (five fields) still reads, with none. */
    @Test fun `a form entry keeps the other pages of its field through the file, and an older line without them still reads`() {
        val id = com.tworabbitssoftware.foldmark.core.model.FormFieldId("copy")
        roundTrip(
            EditOp.SetField(0, id, "Off", "Yes", listOf(1)),
            EditOp.SetField(0, id, "Off", "Yes", listOf(1, 2, 7)),
            EditOp.SetField(3, id, "", "Čačak", listOf(0)),
        )
        val plain = EditOp.SetField(0, id, "Off", "Yes")
        assertEquals("a line of five fields is the line of an older journal", 5, EditOpCodec.tagAndFields(plain).size)
        assertEquals(plain, EditOpCodec.fromFields(EditOpCodec.tagAndFields(plain)))
        assertEquals(listOf(0), plain.pages)
        assertEquals(listOf(0, 1), EditOp.SetField(0, id, "Off", "Yes", listOf(1)).pages)
        assertEquals("undo keeps the pages", EditOp.SetField(0, id, "Yes", "Off", listOf(1)), EditOp.SetField(0, id, "Off", "Yes", listOf(1)).opposite())
        assertNull("a page number that is not a number is a damaged line", EditOpCodec.fromFields(listOf("F", "0", "x", "y", "z", "a,b")))
    }

    @Test fun `a form entry line that is cut short or has a bad escape is dropped like any damaged line`() {
        assertNull(EditOpCodec.fromFields(listOf("F", "0", "6e616d65", "~")))
        assertNull(EditOpCodec.fromFields(listOf("F", "0", "6e616d65", "zz", "~")))
        assertNull(EditOpCodec.fromFields(listOf("F", "0", "", "~", "~")))
    }
}
