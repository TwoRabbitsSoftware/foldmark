// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The "retired" note and the clearing of a retired document's folder (technical-approach section 5 step 4 rule 4; F-03 "One document per file"; cycles 41 and 42).
 *
 * A folder that no registry entry names may hold the app's ONLY copy of a file, so it is never removed only because nothing names it. The retirement of a clean
 * document therefore goes in this order: **(1) the note is written in its folder, (2) its Home and registry entries go, (3) the folder is cleared.** A kill at any
 * point leaves either a folder that is still named (kept) or a folder with the note (removed by WO-11's sweep), never an un-noted folder that nothing names.
 *
 * **The clearing is one step: the folder is renamed out of `docs/`** into `docs-trash/` (an atomic rename, never a delete in place that a kill could cut in the
 * middle), and WO-11's sweep empties `docs-trash/`; until then nothing reads it. The note goes with the folder, so it is "deleted last" by construction.
 */
object RetiredFolder {
    const val TRASH = "docs-trash"

    /** The folder carries the note: a retirement was started (and maybe not finished). */
    fun isNoted(dirs: DocumentDirs): Boolean = dirs.retiredNote.isFile

    /** The note is there AND says what a note says (`retired=1`). A damaged note is not one: the sweep (WO-11) then treats the folder as one nobody retired, and keeps it. */
    fun noteIsIntact(dirs: DocumentDirs): Boolean = KeyValueFile.read(dirs.retiredNote)?.get("retired") == "1"

    /** Writes the note (whole or not at all). An exception means the retirement must not go on: nothing has been changed yet. */
    @Throws(IOException::class)
    fun writeNote(dirs: DocumentDirs) {
        dirs.root.mkdirs()
        KeyValueFile.write(dirs.retiredNote, linkedMapOf("retired" to "1"))
    }

    /** The mark "removed by the user after a confirmed copy" is there and whole (cycle 47). A damaged one, or none, is not a mark. */
    fun removedByUserMarkIsIntact(dirs: DocumentDirs): Boolean = KeyValueFile.read(dirs.removedByUserMark)?.get("removedByUser") == "1"

    /** Writes the mark (whole or not at all). An exception means the removal must not go on. */
    @Throws(IOException::class)
    fun writeRemovedByUserMark(dirs: DocumentDirs) {
        dirs.root.mkdirs()
        KeyValueFile.write(dirs.removedByUserMark, linkedMapOf("removedByUser" to "1"))
    }

    /** Takes the note away (the document stays). True when there is no note afterwards. */
    fun removeNote(dirs: DocumentDirs): Boolean = dirs.retiredNote.delete() || !dirs.retiredNote.exists()

    /**
     * Clears the folder of [id] in one step: it is renamed to `docs-trash/<id>` (with a number added when that name is taken). [midClear] is a test seam called
     * right before the rename. True when the folder is gone from `docs/` (also when it was not there); false when the rename failed, and the noted folder is left
     * where it is for the next retirement or the sweep.
     */
    fun clear(appRoot: File, id: DocumentId, midClear: () -> Unit = {}): Boolean {
        val from = DocumentDirs.of(appRoot, id).root
        if (!from.exists()) return true
        val trash = File(appRoot, TRASH)
        trash.mkdirs()
        var to = File(trash, id.value)
        var n = 0
        while (to.exists()) to = File(trash, "${id.value}-${++n}")
        midClear()
        return try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: IOException) {
            false
        }
    }
}
