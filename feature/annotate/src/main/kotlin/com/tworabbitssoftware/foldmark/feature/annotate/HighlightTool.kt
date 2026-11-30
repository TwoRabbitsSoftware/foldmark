// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.ReloadHook
import com.tworabbitssoftware.foldmark.core.session.AnnotationObjects
import com.tworabbitssoftware.foldmark.core.session.EngineReplay
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange

/**
 * The one highlight of M1 (a pattern for the tools of M4, not the full set): select **one word** with a long press ([selectWord], through the
 * engine's `wordAt`), then [highlight] it in one colour.
 *
 * Every edit goes through the session's [DocumentSession.applyEdit], which waits while a manual Save runs or a swap or reload is in progress, applies
 * the edit to the live document, and only then journals it. So the tool needs no check of its own for "editing waits during a save".
 */
class HighlightTool(private val engine: PdfEngine) {
    /** The word under a point of [page] (zero-based; [x] and [y] in PDF points from the top-left corner of the page as shown), or null if there is none. */
    suspend fun selectWord(session: DocumentSession, page: Int, x: Float, y: Float): TextRange? = session.wordAt(page, x, y)

    /**
     * Highlights [range] in [colorArgb]. Returns the journal entry. The session marks the page changed after every edit (also when it failed: a failed journal
     * write reopens the document, and the pictures must follow what the document shows now), so this tool does not.
     *
     * @throws java.io.IOException when the engine could not add the highlight or the journal could not be written (the caller shows the failure).
     */
    suspend fun highlight(session: DocumentSession, range: TextRange, colorArgb: Int = YELLOW): EditJournalEntry {
        require(range.quads.isNotEmpty()) { "A highlight needs at least one shape" }
        // the time it is made goes into the journal and into the file as the mark's /CreationDate and /M (F-43), and a replay keeps it
        val madeAt = System.currentTimeMillis()
        return session.applyEdit(EditOp.AddHighlight(range.page, range.quads, colorArgb, madeAt)) { handle: DocumentHandle ->
            engine.addHighlight(handle, range.page, range.quads, colorArgb, madeAt)
        }
    }

    companion object {
        /** The colour of the highlight: opaque yellow (the engine draws it with a multiplying blend, so the text stays readable). */
        const val YELLOW: Int = 0xFFFFFF00.toInt()
    }
}

/**
 * The edit layer's turn inside a reload, a swap or an open ([DocumentSession.reloadHook]): puts the journal's entries into the new document so the
 * highlights come back. Each entry is added once, because the session hands over only the entries after the base mark. If an entry cannot be added
 * the exception reaches the session, which ends the reload Failed (or fails the swap and changes nothing): never Open without the user's edits.
 */
class JournalReplay(private val engine: PdfEngine) : ReloadHook {
    private val replay = EngineReplay(engine)

    override fun bind(objects: AnnotationObjects) = replay.bind(objects)

    override suspend fun onReloaded(handle: DocumentHandle, entries: List<EditJournalEntry>) {
        // every operation, the M1 highlight and the operations of the annotation core (WO-17), is applied in the one place that knows how (also used by undo and redo);
        // an operation whose annotation is gone throws AnnotationNotFoundException, which fails the replay like any other failure
        replay.onReloaded(handle, entries)
    }
}
