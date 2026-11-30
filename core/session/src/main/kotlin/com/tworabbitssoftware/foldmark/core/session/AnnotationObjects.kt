// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle

/**
 * **The session's map from the id of an annotation the app made (`fm-`) to its object number, for one run** (cycle 55, round 3). MuPDF gives a new object the next number at the end of the
 * file's list and makes an annotation's appearance (an object too) only when a page is loaded or updated, so a replay may give an annotation the app made **another number than the live run did**.
 * So the journalled `obj` of an `fm-` delete or restore is the record of the run that wrote it, not the truth of this run: this map is.
 *
 * It is set when an add (or the replay of an add) makes the annotation and when a delete (or its replay) finds it by its `/NM` among the page's `/Annots`; it keeps the number after the delete took
 * the annotation out of the list, so the restore finds it. **It is per open document** (a reload opens a new handle, with its own numbers) and ends with the run. An `obj-<n>` id needs no entry:
 * its number is in the id and in the journal.
 */
class AnnotationObjects {
    private val numbers = HashMap<DocumentHandle, HashMap<AnnotationId, Int>>()

    /** Remembers that, in the document [handle], the annotation [id] is object [obj]. */
    @Synchronized fun set(handle: DocumentHandle, id: AnnotationId, obj: Int) {
        numbers.getOrPut(handle) { HashMap() }[id] = obj
    }

    /** The object number of [id] in the document [handle] in this run, or null when this run has not seen it made or deleted. */
    @Synchronized fun get(handle: DocumentHandle, id: AnnotationId): Int? = numbers[handle]?.get(id)

    /** Forgets every document but [handle]: a reload or a swap opened a new one, and the old numbers mean nothing in it. */
    @Synchronized fun keepOnly(handle: DocumentHandle) {
        numbers.keys.retainAll(setOf(handle))
    }

    /** Forgets everything (the document was closed). */
    @Synchronized fun clear() {
        numbers.clear()
    }
}
