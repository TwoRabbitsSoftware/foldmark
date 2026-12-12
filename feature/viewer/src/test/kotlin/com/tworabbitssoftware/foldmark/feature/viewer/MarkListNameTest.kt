// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** F-43 (cycle marks-in-reading): the names of the marks in "Marks on this page". The strings are given here as the app's English ones. Sample text uses place names. */
class MarkListNameTest {
    private val english = mapOf(
        R.string.annotation_type_highlight to "Highlight",
        R.string.annotation_type_ink to "Drawing",
        R.string.annotate_colour_yellow to "Yellow",
        R.string.annotate_colour_red to "Red",
        R.string.mark_name_kind_colour to "%1\$s, %2\$s",
        R.string.mark_name_with_words to "%1\$s: %2\$s",
        R.string.mark_kind_signature to "Signature",
        R.string.mark_kind_note to "Note",
        R.string.mark_kind_stamp to "Stamp",
        R.string.mark_kind_text_box to "Text box",
        R.string.annotation_date_today to "today, %1\$s",
    )

    private fun string(id: Int, args: Array<out Any>): String = String.format(english[id] ?: error("no English string given for $id"), *args)

    private fun mark(kind: AnnotationKind, argb: Int = 0xFFFFEB3B.toInt(), other: OtherAnnotationKind? = null, note: String? = null, author: String? = null) =
        AnnotationInfo(AnnotationId.ofObject(5), 0, kind, argb, 1f, author, null, PageRect(10f, 10f, 50f, 20f), movable = kind.canMove, otherKind = other, noteText = note)

    @Test fun `a markup is its kind and colour, then the first words of its text`() {
        assertEquals("Highlight, yellow: Čačak Ćuprija Đurđevdan Šabac…", markListName(mark(AnnotationKind.Highlight), "Čačak Ćuprija Đurđevdan Šabac Žabalj Ljig", 0L, ::string))
        assertEquals("a short text is whole", "Highlight, yellow: Čačak Ćuprija", markListName(mark(AnnotationKind.Highlight), "Čačak  Ćuprija", 0L, ::string))
        assertEquals("no text: the kind and the colour", "Highlight, yellow", markListName(mark(AnnotationKind.Highlight), null, 0L, ::string))
    }

    @Test fun `ink is its kind and colour, a signature and the other kinds by their type, a note with its first words`() {
        assertEquals("Drawing, red", markListName(mark(AnnotationKind.Ink, argb = 0xFFE53935.toInt()), null, 0L, ::string))
        assertEquals("Signature", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.Signature), null, 0L, ::string))
        assertEquals("Note: Meet at Šabac", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.Note, note = "Meet at Šabac"), null, 0L, ::string))
        assertEquals("Stamp", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.Stamp), null, 0L, ::string))
        assertEquals("Text box", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.TextBox), null, 0L, ::string))
    }

    @Test fun `the author is added only when the mark has one, as SH-06's header shows it`() {
        assertEquals("Stamp, Zrenjanin", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.Stamp, author = "Zrenjanin"), null, 0L, ::string))
        assertEquals("a blank author is none", "Stamp", markListName(mark(AnnotationKind.Other, other = OtherAnnotationKind.Stamp, author = " "), null, 0L, ::string))
    }

    @Test fun `first words`() {
        assertNull(firstWords(null))
        assertNull(firstWords("   "))
        assertEquals("Čačak Ćuprija Đurđevdan Šabac…", firstWords("Čačak Ćuprija Đurđevdan Šabac Žabalj"))
    }
}
