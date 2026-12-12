// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import java.util.UUID

/**
 * The name of one annotation inside a document, so a later operation (delete, move, resize, recolour, an undo) finds it again **after a reload** (WO-17, technical-approach section 4).
 *
 * - An annotation **this app makes** carries a Foldmark id, written into the annotation itself (its `/NM` name, which every other reader keeps): [newId], "fm-" and a random number.
 * - An annotation **made in another app** gets an id when it is first touched, from its object number (`obj-<number>`, [ofObject]): an incremental save keeps the number, so the id
 *   finds the same annotation after a save. The engine does not write anything into that annotation to name it.
 *
 * **Added in WO-17 (m4a-annotation-core), in its interface commit, which stays frozen until WO-18, WO-19 and WO-20 are merged.**
 */
@JvmInline
value class AnnotationId(val value: String) {
    init {
        require(value.isNotBlank()) { "An annotation id is not blank" }
        require(value.none { it == '\t' || it == '\n' || it == ';' || it == ',' }) { "An annotation id has no tab, line break, comma or semicolon: $value" }
    }

    /** True for an id this app gave (so the annotation carries it as its name). */
    val isOurs: Boolean get() = value.startsWith(OURS)

    override fun toString(): String = value

    companion object {
        private const val OURS = "fm-"
        private const val OBJECT = "obj-"

        /** A new id for an annotation this app is about to make. */
        fun newId(): AnnotationId = AnnotationId(OURS + UUID.randomUUID().toString())

        /** The id of an annotation made elsewhere, from its object number. */
        fun ofObject(number: Int): AnnotationId = AnnotationId(OBJECT + number)
    }
}

/** The four text markups (F-40). */
enum class MarkupKind { Highlight, Underline, StrikeOut, Squiggly }

/**
 * A point of a stroke, in PDF points from the page's top-left corner as shown (the space of [Quad]).
 *
 * @property pressure the stylus pressure, 0 to 1, or null for a finger or a pen that does not report it (F-84: pressure changes the width where it is reported; how a varying width is
 *   written into the PDF is WO-20's behaviour). The PDF's own ink list holds no pressure, so an annotation read back from a file has none.
 */
data class InkPoint(val x: Float, val y: Float, val pressure: Float? = null) {
    init {
        require(pressure == null || pressure in 0f..1f) { "A pressure is 0 to 1 or not reported: $pressure" }
    }
}

/** A rectangle on a page, in PDF points from the page's top-left corner as shown. */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun moved(dx: Float, dy: Float) = PageRect(left + dx, top + dy, right + dx, bottom + dy)

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** What kind of annotation it is, for the editing screen (SH-06): the four markups, ink, or anything else another app made (a note, a stamp, a shape...). */
enum class AnnotationKind {
    Highlight, Underline, StrikeOut, Squiggly, Ink, Other;

    /** F-43: text markup can be recoloured or deleted but not moved or resized. */
    val canMove: Boolean get() = this == Ink || this == Other

    val markup: MarkupKind?
        get() = when (this) {
            Highlight -> MarkupKind.Highlight
            Underline -> MarkupKind.Underline
            StrikeOut -> MarkupKind.StrikeOut
            Squiggly -> MarkupKind.Squiggly
            else -> null
        }
}

/**
 * One annotation as the engine reads it (F-43: other apps' annotations too): its id, its type, its colour, its author and date, **its object number and its place in the page's `/Annots` list**
 * (cycle 55: the delete and the restore name the object, and the engine reports both). [quads] is filled for the four markups, [strokes] and [strokeWidthPt] for ink; [bounds] always.
 *
 * @property colorArgb 0xAARRGGBB with full alpha; the opacity is apart ([opacity], 0 to 1), as a PDF keeps it.
 * @property author the author the annotation names (the app writes none, a person's name is never invented), or null.
 * @property dateMillis the modification date in milliseconds since 1970, or null when there is none.
 * @property movable false for text markup (F-43) and for an annotation the engine cannot move.
 * @property objectNumber the number of the annotation's object in the PDF file; it does not change across saves (no save collects garbage), so `obj-<n>` stays valid. 0 when not known.
 * @property indexOnPage the index of the object in the page's `/Annots` list, counted from 0 (pop-ups and links count: it is the position in the PDF array). -1 when not known.
 * @property otherKind what a mark of the kind [AnnotationKind.Other] is (a note, a stamp, a text box, a placed signature...), for its name in "Marks on this page" (F-43); null for the kinds Foldmark makes.
 * @property noteText the first words of a note's text (its `/Contents`), for its name in "Marks on this page"; null for anything else.
 */
data class AnnotationInfo(
    val id: AnnotationId,
    val page: Int,
    val kind: AnnotationKind,
    val colorArgb: Int,
    val opacity: Float,
    val author: String?,
    val dateMillis: Long?,
    val bounds: PageRect,
    val movable: Boolean,
    val quads: List<Quad> = emptyList(),
    val strokes: List<List<InkPoint>> = emptyList(),
    val strokeWidthPt: Float? = null,
    val objectNumber: Int = 0,
    val indexOnPage: Int = -1,
    val otherKind: OtherAnnotationKind? = null,
    val noteText: String? = null,
)

/** What a mark of the kind [AnnotationKind.Other] is, in the plain words of "Marks on this page" (F-43): a note, a stamp, a text box, a placed signature of Foldmark, a shape, or anything else. */
enum class OtherAnnotationKind { Note, Stamp, TextBox, Signature, Shape, Other }
