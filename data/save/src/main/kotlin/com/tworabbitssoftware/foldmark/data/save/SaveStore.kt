// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.model.SaveJournalEntry
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import com.tworabbitssoftware.foldmark.data.files.WorkName
import java.io.File
import java.io.IOException

/** What `meta.kv` holds: facts about the pending save that [SaveJournalEntry] (frozen, in core/model) has no field for. */
data class SaveMeta(
    /** The seq the newest pending file covers: what `markSavedNotSwapped` and `swapBase` are given at Match. */
    val upToSeq: Long,
    /** Whether the newest pending file starts with the old file's bytes, as the engine said. */
    val incremental: Boolean,
    /** Set when Restore has been decided: the original was confirmed intact as the old version, up to [restoreSeq]. Written just before the ledger reset. */
    val restoreSeq: Long? = null,
    /**
     * Set (to "old") when the user's file was read back as the OLD version after a failed copy (the put-back) and only the deletions are left. Written
     * before the first deletion, so a kill part-way is finished at the next start instead of asking again (D-17) with a backup that may be gone.
     */
    val resolved: String? = null,
)

/** What the save journal file of a document is now. */
sealed interface JournalRead {
    /** No journal and no leftover of one being written: no save is pending. */
    data object None : JournalRead

    /** A readable journal. */
    class Present(val entry: SaveJournalEntry) : JournalRead

    /**
     * `journal.kv` itself is there but cannot be read (a damaged file; a write is a rename, so a kill alone does not make one). **A save may be pending**, with a
     * pending file and a backup that nothing names any more. Nothing is deleted and no new save starts. The way out is a Save a copy and then Remove (after the
     * copy's read-back and the user's confirmation), as for "Not available".
     */
    data object Unreadable : JournalRead
}

/**
 * The format of `journal.kv`: its first line after the header is `format=2` and its last line is `end=1` (spec cycle 30). No build that could save ever
 * shipped with another format, so there is no rule for an older one: anything else is "can't tell".
 *
 * `meta.kv` carries the same `format=2` line (and `end=1`), and a `meta.kv` with a missing or unknown format counts as "no companion record" (cycle 31):
 * [SaveStore.readMeta] answers null, as it does for a missing one, which every caller handles (a kill between the journal and meta.kv leaves none, MIN-B).
 */
const val JOURNAL_FORMAT = 2

/**
 * The save journal and `meta.kv` of one document, written whole with a rename (technical-approach section 5, step 3.4). Every read is checked: a
 * damaged file never reads as a half-truth. **A damaged journal is not "no journal"**: [state] says [JournalRead.Unreadable], and every caller that
 * would delete or start something treats that as "a save may be pending" ([readJournal] alone cannot tell the two apart; use it only where both
 * answers lead to the same safe action).
 */
class SaveStore(val dirs: DocumentDirs, private val midWrite: (String) -> Unit = {}) {
    private val journalTemp get() = java.io.File(dirs.journalFile.path + ".tmp")

    /** The journal as the files say now: none, readable, or there but unreadable. */
    fun state(): JournalRead {
        if (dirs.journalFile.exists()) {
            // `journal.kv` is there: it is the journal only if it starts with `format=2` and ends with `end=1`. A missing or unknown format, a missing end,
            // a cut or a damaged file all mean "a save may be pending, and nobody can say what it was".
            val whole = look(dirs.journalFile) as? Look.Whole ?: return JournalRead.Unreadable
            return JournalRead.Present(whole.entry)
        }
        // `journal.kv` is missing (rule 0). A temporary file that is whole (`format=2` ... `end=1`) IS the journal: it is synced before the old journal is
        // deleted and renamed, so it is the cut-off end of a replace. One without `end=1` (or cut inside a line) is a first write that died, a full disk or
        // a kill, before the copy to the user's file could start: there is no journal, and the user's file was never touched. One that ends with `end=1`
        // but has a missing or unknown format cannot be told apart from a real journal: can't tell.
        return when (val seen = look(journalTemp)) {
            is Look.Whole -> JournalRead.Present(seen.entry)
            Look.CantTell -> JournalRead.Unreadable
            Look.Cut -> JournalRead.None
        }
    }

    /** What one journal file looks like. */
    private sealed interface Look {
        /** Missing, cut inside a line, not our file, or not written to its end (no `end=1` last). */
        data object Cut : Look

        /** Written to its end, but the format is missing or not [JOURNAL_FORMAT], or the fields do not make a journal. */
        data object CantTell : Look

        class Whole(val entry: SaveJournalEntry) : Look
    }

    private fun look(file: java.io.File): Look {
        val kv = KeyValueFile.read(file) ?: return Look.Cut
        val marker = KeyValueFile.markerOf(kv)
        if (!marker.complete) return Look.Cut
        if (marker.format != JOURNAL_FORMAT.toString()) return Look.CantTell
        return parse(kv)?.let { Look.Whole(it) } ?: Look.CantTell
    }

    /** True when a save may be pending: a journal, a damaged one, or the leftover of a journal being written. */
    fun mayBePending(): Boolean = state() !is JournalRead.None

    /** The journal (a complete temporary file counts, see [state]), or null when there is none **or it cannot be read**. */
    fun readJournal(): SaveJournalEntry? = (state() as? JournalRead.Present)?.entry

    private fun parse(kv: Map<String, String>): SaveJournalEntry? {
        return try {
            SaveJournalEntry(
                documentId = DocumentId(kv.getValue("documentId")),
                targetUri = kv.getValue("targetUri"),
                state = PendingState.valueOf(kv.getValue("state")),
                pendingFile = kv.getValue("pendingFile"),
                earlierPendingFiles = kv["earlier"]?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList(),
                backupFile = kv.getValue("backupFile"),
                backupCreatedMillis = kv.getValue("backupCreatedMillis").toLong(),
                oldSha256 = kv.getValue("oldSha256"),
                oldSize = kv.getValue("oldSize").toLong(),
                newSha256 = kv.getValue("newSha256"),
                newSize = kv.getValue("newSize").toLong(),
                preCopySize = kv["preCopySize"]?.toLong(),
                preCopyModifiedMillis = kv["preCopyModifiedMillis"]?.toLong(),
                preCopySha256 = kv["preCopySha256"],
            )
        } catch (_: NoSuchElementException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @Throws(IOException::class)
    fun writeJournal(entry: SaveJournalEntry) {
        dirs.ensure()
        KeyValueFile.write(
            dirs.journalFile,
            linkedMapOf(
                "documentId" to entry.documentId.value,
                "targetUri" to entry.targetUri,
                "state" to entry.state.name,
                "pendingFile" to entry.pendingFile,
                "earlier" to entry.earlierPendingFiles.joinToString("\n"),
                "backupFile" to entry.backupFile,
                "backupCreatedMillis" to entry.backupCreatedMillis.toString(),
                "oldSha256" to entry.oldSha256,
                "oldSize" to entry.oldSize.toString(),
                "newSha256" to entry.newSha256,
                "newSize" to entry.newSize.toString(),
                "preCopySize" to entry.preCopySize?.toString(),
                "preCopyModifiedMillis" to entry.preCopyModifiedMillis?.toString(),
                "preCopySha256" to entry.preCopySha256,
            ),
            midWrite = { midWrite("journal") },
            format = JOURNAL_FORMAT,
        )
    }

    fun readMeta(): SaveMeta? {
        val kv = KeyValueFile.read(dirs.metaFile) ?: return null
        // a missing or unknown format counts as "no companion record" (cycle 31)
        if (KeyValueFile.markerOf(kv).format != JOURNAL_FORMAT.toString()) return null
        return try {
            SaveMeta(kv.getValue("upToSeq").toLong(), kv.getValue("incremental").toBooleanStrict(), kv["restoreSeq"]?.toLong(), kv["resolved"])
        } catch (_: NoSuchElementException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @Throws(IOException::class)
    fun writeMeta(meta: SaveMeta) {
        dirs.ensure()
        KeyValueFile.write(
            dirs.metaFile,
            linkedMapOf(
                "upToSeq" to meta.upToSeq.toString(),
                "incremental" to meta.incremental.toString(),
                "restoreSeq" to meta.restoreSeq?.toString(),
                "resolved" to meta.resolved,
            ),
            midWrite = { midWrite("meta") },
            format = JOURNAL_FORMAT,
        )
    }
}

/**
 * The only way `data/save` deletes a complete version. A deletion needs a [Proof].
 *
 * **What keeps INV-1 in the product is the ORDER of the steps** (pending file, backup, journal, copy, read-back, mark, then the deletions; each
 * deletion comes after the read-back that is its proof), not a check inside [del]: in the product the [Proof] is only logged and handed to the
 * observer. [SaveObserver.beforeDelete] is **test-only**: a test looks at the real files just before each deletion and checks that the user's file
 * reads back as the version the proof names, which is what proves the order right.
 */
internal class GuardedDelete(private val observer: SaveObserver) {
    val log = ArrayList<String>()

    fun del(file: File, proof: Proof) {
        if (!file.exists()) return
        observer.beforeDelete(file, proof)
        log.add("delete ${file.name}")
        file.delete()
    }
}

/** The value of [SaveMeta.resolved] after a put-back that was read back as the old version. */
internal const val RESOLVED_OLD = "old"
