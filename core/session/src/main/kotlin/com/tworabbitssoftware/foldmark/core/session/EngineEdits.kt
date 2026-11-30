// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine

/**
 * Does what [op] says to the open document [handle] (WO-17). It is the one place that turns an operation into engine calls: the journal replay, undo and redo all use it, so an
 * operation is applied the same way when it is made, when it is undone and when it is replayed after a restart.
 *
 * **Which object a delete or a restore acts on** (cycle 55, round 3): for an `fm-` id, **[objects]** (this run's map) names it, not the journalled `obj`, because a replay may number the
 * annotations the app made differently from the live run; a delete finds the annotation by its name among the page's `/Annots` and records its number, a restore uses the recorded number
 * and **only when the map has none** (the delete is already in the base file) the journalled one. For an `obj-<n>` id the journalled `obj` is the truth.
 *
 * Throws [AnnotationNotFoundException] when the operation names an annotation that is not in the document (a replay that meets it fails like any failed replay), and an `IOException` when
 * the engine could not do it or when the operation is an [EditOp.Unreadable] line (the replay fails and the document opens read-only).
 */
suspend fun PdfEngine.applyOp(handle: DocumentHandle, op: EditOp, objects: AnnotationObjects = AnnotationObjects()) {
    when (op) {
        is EditOp.AddHighlight -> addHighlight(handle, op.page, op.quads, op.colorArgb, op.createdAtMillis)
        is EditOp.AddMarkup -> {
            addMarkup(handle, op.page, op.kind, op.quads, op.colorArgb, op.opacity, op.id, op.createdAtMillis)
            noteObject(handle, op.id, objects)
        }
        is EditOp.AddInk -> {
            addInk(handle, op.page, op.strokes, op.colorArgb, op.thicknessPt, op.opacity, op.id, op.createdAtMillis)
            noteObject(handle, op.id, objects)
        }
        is EditOp.AddTypedSignature -> {
            addTypedSignature(handle, op.page, op.rect, op.text, op.style, op.colorArgb, op.id)
            noteObject(handle, op.id, objects)
        }
        is EditOp.DeleteAnnotation -> {
            if (op.id.isOurs) {
                val found = annotation(handle, op.id) ?: throw AnnotationNotFoundException(op.id)
                objects.set(handle, op.id, found.objectNumber)
                deleteAnnotation(handle, op.page, op.id, found.objectNumber)
            } else {
                deleteAnnotation(handle, op.page, op.id, op.obj)
            }
        }
        is EditOp.RestoreAnnotation -> restoreAnnotation(handle, op.page, op.id, if (op.id.isOurs) objects.get(handle, op.id) ?: op.obj else op.obj, op.at)
        is EditOp.MoveAnnotation -> moveAnnotation(handle, op.id, op.dx, op.dy)
        is EditOp.ResizeAnnotation -> resizeAnnotation(handle, op.id, op.to)
        is EditOp.RecolourAnnotation -> recolourAnnotation(handle, op.id, op.toArgb, op.toOpacity)
        is EditOp.SetField -> setFieldValue(handle, op.page, op.field, op.to)
        is EditOp.Unreadable -> throw java.io.IOException("The journal holds an operation this version cannot read")
    }
}

/** Records the object number the engine gave the annotation [id] the app just made. */
private suspend fun PdfEngine.noteObject(handle: DocumentHandle, id: AnnotationId, objects: AnnotationObjects) {
    annotation(handle, id)?.let { objects.set(handle, id, it.objectNumber) }
}

/**
 * The edit layer's replay, for a reload, a swap or an open: puts the journal's entries into the new document through [applyOp], with the **session's** map of object numbers (the session hands it
 * over in [bind]). A replay that cannot apply an entry (an annotation is gone, a line could not be read) throws, and the session opens the document read-only with its entries kept.
 */
class EngineReplay(private val engine: PdfEngine) : ReloadHook {
    private var objects = AnnotationObjects()

    override fun bind(objects: AnnotationObjects) {
        this.objects = objects
    }

    override suspend fun onReloaded(handle: DocumentHandle, entries: List<EditJournalEntry>) {
        for (entry in entries) engine.applyOp(handle, entry.op, objects)
    }
}
