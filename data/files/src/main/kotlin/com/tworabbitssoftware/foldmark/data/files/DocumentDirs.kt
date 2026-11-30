// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import java.io.File

/**
 * The folders of one document, all inside the app's **files** folder, never the cache (NFR-26: Android may empty the cache when space is low).
 *
 * - `work/` holds the working copies: the private copy the engine reads, and each confirmed new version that became the working copy. Pending files
 *   are made here too, so that a confirmed one **is** the new working copy and never has to be moved (a move would be one more step a kill could cut).
 * - `save/` holds the save journal, its small companion `meta.kv`, and the backup.
 */
class DocumentDirs(val root: File) {
    val work = File(root, "work")
    val save = File(root, "save")

    val journalFile = File(save, "journal.kv")
    val metaFile = File(save, "meta.kv")
    val backupFile = File(save, "backup.bin")

    /** The "retired" note of a retired document's folder ([RetiredFolder]): written first, and it leaves with the folder. */
    val retiredNote = File(root, "retired.kv")

    /**
     * "Removed by the user after a confirmed copy" (cycle 47): written into a recovered folder whose notes could not all be read, right before the user's confirmed Remove moves it to `docs-trash/`.
     * Only a folder with this mark intact is emptied from the trash although it may hold an unfinished save.
     */
    val removedByUserMark = File(root, "removed-by-user.kv")

    /** The Save a copy of a recovered entry that was read back as intact, and its name (cycle 47): kept INSIDE the folder, so it goes with the folder to `docs-trash/` and a later folder with the same id never finds it. */
    val confirmedCopyNote = File(root, "confirmed-copy.kv")

    fun ensure() {
        work.mkdirs()
        save.mkdirs()
    }

    /** A path for a new pending file that covers the journal's entries up to [seq]. The number only has to be new. */
    fun newWorkFile(seq: Long): File {
        val used = work.listFiles().orEmpty().mapNotNull { WorkName.parse(it.name)?.n }.maxOrNull() ?: 0L
        return File(work, WorkName.format(seq, used + 1))
    }

    companion object {
        /** Where the documents live: `<app files folder>/foldmark/docs/<id>`. */
        fun of(appRoot: File, id: com.tworabbitssoftware.foldmark.core.model.DocumentId) = DocumentDirs(File(File(appRoot, "docs"), id.value))
    }
}

/** A working-copy file name carries the seq it contains ("work-s7-3.pdf"), so a start-up that lost track can match it to the ledger's base mark. */
object WorkName {
    class Parsed(val seq: Long, val n: Long)

    private val pattern = Regex("""work-s(\d+)-(\d+)\.pdf""")

    fun format(seq: Long, n: Long) = "work-s$seq-$n.pdf"

    fun parse(name: String): Parsed? {
        val m = pattern.matchEntire(name) ?: return null
        return Parsed(m.groupValues[1].toLong(), m.groupValues[2].toLong())
    }
}
