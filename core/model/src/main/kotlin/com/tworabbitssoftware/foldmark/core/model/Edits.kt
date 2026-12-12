// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * One line of the **edit journal**: an unsaved edit, written within 2 seconds of the edit and always in `onStop` (F-72), so a closed
 * or killed app loses nothing. Owned by `core/session`. It is not the save journal ([SaveJournalEntry]); the two never share a file.
 *
 * @property seq the position of the edit in the journal, starting at 1 and rising by 1; replay goes in this order.
 * @property timeMillis when the edit was made, in milliseconds since 1970.
 */
data class EditJournalEntry(val documentId: DocumentId, val seq: Long, val timeMillis: Long, val op: EditOp)

/**
 * What an edit did. M1 had only the highlight ([AddHighlight]); **WO-17 (m4a-annotation-core) adds the operations of the annotation core**: add a markup, add ink, delete, restore, move, resize
 * and recolour (F-40, F-41, F-43). Every one of them names its annotation by an [AnnotationId], so it finds it again after a reload, and every one except the old highlight has an
 * [opposite]: undo appends the opposite operation (F-45, technical-approach section 4). **Added in WO-17's interface commit; frozen until WO-18, WO-19 and WO-20 are merged.**
 *
 * **Delete keeps the annotation's object in the file** (cycle 55, F-43): it takes the annotation (and its pop-up) out of the page's `/Annots` list, and its opposite, [RestoreAnnotation], puts the
 * same object back at the same place. So an undone delete is the same object with the same author, date and appearance, for every kind of annotation, and `obj-<n>` ids stay valid.
 */
sealed interface EditOp {
    /** A highlight over [quads] on [page] (zero-based) in colour [colorArgb]. **The M1 operation, kept so older journals replay; it has no id and no opposite** (the tools of M4 add [AddMarkup]). */
    data class AddHighlight(val page: Int, val quads: List<Quad>, val colorArgb: Int, val createdAtMillis: Long = 0L) : EditOp

    /** A text markup of [kind] over [quads] on [page], in colour [colorArgb] and [opacity] (0 to 1), named [id]. */
    data class AddMarkup(val page: Int, val kind: MarkupKind, val quads: List<Quad>, val colorArgb: Int, val opacity: Float, val id: AnnotationId, val createdAtMillis: Long = 0L) : EditOp

    /** One ink annotation of [strokes] (each a list of points) on [page], [thicknessPt] wide, in colour [colorArgb] and [opacity], named [id]. */
    data class AddInk(val page: Int, val strokes: List<List<InkPoint>>, val colorArgb: Int, val thicknessPt: Float, val opacity: Float, val id: AnnotationId, val createdAtMillis: Long = 0L) : EditOp

    /**
     * **A typed signature** (F-55, WO-22): a FreeText annotation named [id] in [rect] on [page] whose appearance the engine writes itself: [text] in the handwriting font of [style] (Open Sans for a letter the
     * style lacks, when it has it), in colour [colorArgb], at weight 400, laid out to fit [rect] and centred in it. The text is kept as the annotation's contents and the style as a private key of its own, so a
     * move, a resize or a recolour writes the appearance again from them (MuPDF's own FreeText drawing would use its built-in font). **Added by WO-22 (additions only).** A letter no bundled font has makes the
     * engine refuse (nothing is changed): the pad lists such letters and does not offer to place them. A drawn signature is an [AddInk]: ink needs no font.
     */
    data class AddTypedSignature(val page: Int, val rect: PageRect, val text: String, val style: TypeStyle, val colorArgb: Int, val id: AnnotationId) : EditOp

    /**
     * The annotation [id] on [page] was deleted: its object, number [obj], was taken out of the page's `/Annots` list, where it stood at index [at] (with its pop-up, which comes back with it).
     * **The engine reports [obj] and [at]** ([AnnotationInfo.objectNumber] and [AnnotationInfo.indexOnPage]); the session builds every delete from them. Before it acts, the delete checks that
     * the annotation [id] names is the object [obj]; if not, the replay fails (the document opens read-only, §4). Its opposite is [RestoreAnnotation].
     */
    data class DeleteAnnotation(val page: Int, val id: AnnotationId, val obj: Int, val at: Int) : EditOp

    /**
     * **A form entry** (F-50, WO-21): the field [field] on [page] was set from [from] to [to] (a text, a check box's state, a radio button's export value, a choice: see [FormField.value]). **Its opposite is the
     * same operation the other way round**, so an entry replays, undoes and redoes like any edit (F-45) and needs no engine report to be undone. The engine refuses it (nothing is changed) when the field is
     * read-only, the text is longer than the field's limit or the value is not one of the field's choices. **Added by WO-21 (additions only).**
     *
     * [alsoOn] are the **other pages that hold a box of the same field** (K27): the engine draws every box of a field, so an entry changes their pictures too, and [pages] lists them so the viewer draws
     * them again (undo and redo replay the same list, because [opposite] keeps it). Empty for a field with one box.
     */
    data class SetField(val page: Int, val field: FormFieldId, val from: String, val to: String, val alsoOn: List<Int> = emptyList()) : EditOp

    /**
     * The annotation [id] on [page], object number [obj], was put back into the page's `/Annots` list at index [at] (its pop-up right after it); the opposite of [DeleteAnnotation]. If the list is
     * shorter than [at] now, it goes at the end (replay does the same, so it gives the same list). Before it acts it checks that object [obj] is an annotation [id] names and that it is not in the list.
     */
    data class RestoreAnnotation(val page: Int, val id: AnnotationId, val obj: Int, val at: Int) : EditOp

    /** The annotation [id] on [page] was moved by ([dx], [dy]) points. Not for text markup (F-43). */
    data class MoveAnnotation(val page: Int, val id: AnnotationId, val dx: Float, val dy: Float) : EditOp

    /** The annotation [id] on [page] was resized from [from] to [to]. Not for text markup (F-43). */
    data class ResizeAnnotation(val page: Int, val id: AnnotationId, val from: PageRect, val to: PageRect) : EditOp

    /** The annotation [id] on [page] was recoloured from [fromArgb] and [fromOpacity] to [toArgb] and [toOpacity]. */
    data class RecolourAnnotation(val page: Int, val id: AnnotationId, val fromArgb: Int, val toArgb: Int, val fromOpacity: Float, val toOpacity: Float) : EditOp

    /**
     * **A whole journal line this version cannot read** (a line of a newer version after a downgrade, or one that does not decode): its checksum was right, so it is not a line cut short by
     * a kill. [line] is the line without its checksum, kept exactly as it was so the journal is never rewritten without it. **No tool makes it.** Replaying it fails (the document opens read-only
     * with its entries kept, §4); it has no opposite.
     */
    data class Unreadable(val line: String) : EditOp
}

/**
 * True when undo can take this operation back: every operation of the annotation core. False for the M1 highlight (it has no id) and for an unreadable line: an edit like that **ends the undo
 * history** instead, so Undo never steps over it to something older.
 */
val EditOp.isUndoable: Boolean
    get() = when (this) {
        is EditOp.AddHighlight, is EditOp.Unreadable -> false
        else -> true
    }

/**
 * The pages (zero-based) this operation changes: the session tells the viewer to draw each of them again after every edit it applies (WO-22's placed signature was saved but never drawn
 * because the placer was the one caller that did not say so). **An operation that names two pages must list both here.** An unreadable line changes no page.
 */
val EditOp.pages: List<Int>
    get() = when (this) {
        is EditOp.AddHighlight -> listOf(page)
        is EditOp.AddMarkup -> listOf(page)
        is EditOp.AddInk -> listOf(page)
        is EditOp.AddTypedSignature -> listOf(page)
        is EditOp.DeleteAnnotation -> listOf(page)
        is EditOp.RestoreAnnotation -> listOf(page)
        is EditOp.MoveAnnotation -> listOf(page)
        is EditOp.ResizeAnnotation -> listOf(page)
        is EditOp.RecolourAnnotation -> listOf(page)
        is EditOp.SetField -> listOf(page) + alsoOn.filter { it != page }
        is EditOp.Unreadable -> emptyList()
    }

/**
 * This operation with its creation time set to [now] when it is an add that has none (0): the time a mark is first made. **An add that has one keeps it** (a journal line replayed, a redo), so the date
 * of a mark never moves. Other operations are returned as they are. The time is written into the journal ([createdAtMillis] of the add) and the engine writes it as the mark's /CreationDate and /M.
 */
fun EditOp.withCreationTime(now: Long): EditOp = when {
    this is EditOp.AddHighlight && createdAtMillis == 0L -> copy(createdAtMillis = now)
    this is EditOp.AddMarkup && createdAtMillis == 0L -> copy(createdAtMillis = now)
    this is EditOp.AddInk && createdAtMillis == 0L -> copy(createdAtMillis = now)
    else -> this
}

/**
 * The operation that undoes this one (F-45), or null when there is none:
 * - a delete's opposite is the restore of the same object, and a restore's is the delete (the same four fields);
 * - a move's opposite is the move back; a resize's is the resize back; a recolour's is the old colour;
 * - **an add's opposite is a delete of the annotation, which needs the object number and the place the engine reports now**: pass [found], the engine's [AnnotationInfo] of the annotation named
 *   by the add, and the result is `DeleteAnnotation(page, id, found.objectNumber, found.indexOnPage)`. Without [found] (or with one whose id is not the add's) an add has no opposite here;
 * - the M1 highlight and an unreadable line have none.
 *
 * Applying the opposite and then its opposite gives the first operation back for every operation but an add (an add's opposite's opposite is the restore of the object the add made, so the
 * redo of an undone add puts the same object back and never makes a second one with the same name).
 */
fun EditOp.opposite(found: AnnotationInfo? = null): EditOp? = when (this) {
    is EditOp.AddHighlight -> null
    is EditOp.AddMarkup -> deleteOf(page, id, found)
    is EditOp.AddInk -> deleteOf(page, id, found)
    is EditOp.AddTypedSignature -> deleteOf(page, id, found)
    is EditOp.DeleteAnnotation -> EditOp.RestoreAnnotation(page, id, obj, at)
    is EditOp.RestoreAnnotation -> EditOp.DeleteAnnotation(page, id, obj, at)
    is EditOp.MoveAnnotation -> EditOp.MoveAnnotation(page, id, -dx, -dy)
    is EditOp.ResizeAnnotation -> EditOp.ResizeAnnotation(page, id, to, from)
    is EditOp.RecolourAnnotation -> EditOp.RecolourAnnotation(page, id, toArgb, fromArgb, toOpacity, fromOpacity)
    is EditOp.SetField -> EditOp.SetField(page, field, to, from, alsoOn)
    is EditOp.Unreadable -> null
}

private fun deleteOf(page: Int, id: AnnotationId, found: AnnotationInfo?): EditOp? =
    if (found == null || found.id != id || found.objectNumber <= 0 || found.indexOnPage < 0) null else EditOp.DeleteAnnotation(page, id, found.objectNumber, found.indexOnPage)
