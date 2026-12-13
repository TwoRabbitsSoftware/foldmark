// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * The real [EditLedger]: the edit journal of one document and its marks, kept in two small files in one private folder
 * (technical-approach sections 4 and 5).
 *
 * - **`journal`** holds one line per edit, appended and forced to disk **before** [append] returns, so the "within two seconds, and in `onStop`" rule
 *   (F-72) is met with room to spare: a kill a moment after an edit loses nothing. A line cut short by a kill is dropped when the ledger is read.
 * - **`state`** holds everything else: the working-copy address, the base mark, the saved mark, the "saved but not swapped" mark, the open-time record,
 *   the newest seq and the floor (entries up to it are gone). **It is replaced with one rename**, so whatever is changed together in it changes all
 *   or not at all, and a kill leaves the old state or the new one: [commitSwap] (address + base mark + saved mark), [markSavedNotSwapped] (mark +
 *   record) and [discardUpTo] (floor + both marks + record).
 *
 * Seq numbers rise by 1 from 1 and **are never used again**: [lastSeq] is the highest number ever given, it is persisted with the state (also when the journal is
 * rewritten), and a Discard or a Restore does not lower it. So a running save that covers seq N can never see a new edit take the number of an entry thrown away.
 *
 * **A failed write leaves nothing behind:** [append] cuts the journal back to its length before the write (so no fragment is glued to the next line and no seq is on disk
 * twice); if the cut fails too, appends are refused until the journal is rewritten from memory. [discardUnsaved] changes memory only after the disk was changed.
 *
 * Every call runs under one lock, on [io]. Reading (the constructor) is blocking and small. Entries are kept in memory as well.
 *
 * @param directory this document's folder; made when first needed.
 */
class FileEditLedger(
    val id: DocumentId,
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val journalIo: JournalFileIo = JournalFileIo.Default,
) : EditLedger {
    private val lock = Mutex()

    /** True when a failed append could not be cut back: the journal file may end in a fragment, and no append is allowed until it is rewritten from memory. */
    private var journalDirty = false

    /** The `last` the state file holds, so a rewrite of the journal can persist a higher one first. */
    private var persistedLast = 0L

    /**
     * False when a state file exists but could not be read (damaged, or a header this version does not know), or a line of it did not parse: then the marks in memory are defaults, and the
     * load-time repair of a damaged journal must not write them over the real state. A state that was loaded, or that does not exist yet, is trusted; so is one
     * the ledger has written itself.
     */
    private var stateTrusted = true
    private val journalFile = File(directory, JOURNAL)
    private val stateFile = File(directory, STATE)

    private val entries = ArrayList<EditJournalEntry>()
    private var base = 0L
    private var saved = 0L
    private var pending: Long? = null
    private var record: OpenRecord? = null
    @Volatile private var address: File? = null
    private var last = 0L
    private var floor = 0L

    private val _unsavedCount = MutableStateFlow(0)
    private val _discardableCount = MutableStateFlow(0)
    private val _lastSeq = MutableStateFlow(0L)
    private val _base = MutableStateFlow(0L)
    private val _saved = MutableStateFlow(0L)

    override val unsavedCount: StateFlow<Int> = _unsavedCount.asStateFlow()
    override val discardableCount: StateFlow<Int> = _discardableCount.asStateFlow()
    override val lastSeq: StateFlow<Long> = _lastSeq.asStateFlow()
    override val baseUpToSeq: StateFlow<Long> = _base.asStateFlow()
    override val savedUpToSeq: StateFlow<Long> = _saved.asStateFlow()

    /** The working-copy address the last [commitSwap] wrote, or null if none was ever written. `data/files` reads it to reopen the right file. */
    val workingCopy: File? get() = address

    /**
     * True when the state file was read (or there is none): the marks in memory are the real ones. False means they are defaults and must not be acted on (see
     * [stateTrusted]): [FileEditLedgers.forget] keeps such a ledger, because it may be the only trace of unsaved work.
     */
    val isTrusted: Boolean get() = stateTrusted

    override fun workingCopy(): File? = address

    /**
     * Which file the document is to be opened from, and whether the journal may be replayed into it (see [OpenBase]). Once a save has made a working copy
     * its address is kept here, and that file is the base the journal's marks and entries refer to:
     * - the copy is there and readable: open it ([OpenBase.WorkingCopy]);
     * - **the copy is missing or unreadable while the ledger has entries or marks**: the picked file is the wrong base for them, so it is opened **without
     *   replaying and read-only** ([OpenBase.PickedFileReadOnly]); nothing is replayed onto it and the journal is kept;
     * - **no address was recorded, but a base, saved or "saved but not swapped" mark exists** (a save was made and the process died before the first swap
     *   recorded the copy): the same, [OpenBase.PickedFileReadOnly]. The picked file already holds what was saved, and replaying every entry onto it would add
     *   the saved highlights a second time;
     * - otherwise (no copy was ever made and no mark exists, so at most entries from before any save, or nothing depends on the copy): the picked file as
     *   before ([OpenBase.PickedFile]).
     *
     * **An untrusted state** (see [stateTrusted]) comes first: [OpenBase.PickedFileReadOnly], unreplayed. [writeState] refuses while the state is untrusted, so
     * nothing here overwrites the real state file; a Discard does not end read-only either (it needs [writeState]).
     */
    override suspend fun openBase(): OpenBase = locked {
        // A state file that exists but cannot be read (damaged, or a header this version does not know) says nothing about the marks: the defaults in memory
        // are not the real ones. Whatever the journal holds, the picked file is not known to be its base: read-only and unreplayed (cycle 33).
        if (!stateTrusted) return@locked OpenBase.PickedFileReadOnly
        val hasMarks = base > 0 || saved > 0 || pending != null
        val copy = address ?: return@locked if (hasMarks) OpenBase.PickedFileReadOnly else OpenBase.PickedFile
        when {
            copy.isFile && copy.canRead() -> OpenBase.WorkingCopy(copy)
            hasMarks || entries.isNotEmpty() -> OpenBase.PickedFileReadOnly
            else -> OpenBase.PickedFile
        }
    }

    init {
        loadState()
        loadJournal()
        publish()
    }

    // ---------------------------------------------------------------- the EditLedger calls

    override suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord) = locked {
        val oldPending = pending
        val oldRecord = this.record
        pending = upToSeq
        this.record = record
        try {
            writeState() // the mark and the record in one rename
        } catch (e: IOException) {
            pending = oldPending
            this.record = oldRecord
            throw e
        }
        publish()
    }

    override suspend fun savedNotSwappedUpTo(): Long? = locked { pending }

    override suspend fun openRecord(): OpenRecord? = locked { record }

    override suspend fun entriesAfterBase(): List<EditJournalEntry> = locked { entries.filter { it.seq > base } }

    override suspend fun entriesAfter(seq: Long): List<EditJournalEntry> = locked { entries.filter { it.seq > seq } }

    override suspend fun append(op: EditOp): EditJournalEntry = locked {
        directory.mkdirs()
        if (journalDirty) {
            rewriteJournal(entries) // from memory; if this fails too, the append is refused
            journalDirty = false
        }
        val entry = EditJournalEntry(id, last + 1, clock(), op)
        val lengthBefore = if (journalFile.exists()) journalFile.length() else 0L
        try {
            journalIo.append(journalFile, (encode(entry) + "\n").toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            // Part of the line, or all of it, may be on disk. Cut the journal back to what it was, so the next line is not glued to a fragment and no seq
            // is on disk twice. If the cut fails too, appends are refused until the journal is rewritten from memory.
            // One rare case stays: the whole line was written but its fsync failed, and the cut fails too. The edit is reported as failed and is taken out of
            // the document, but its line is still on disk, so a kill before the next append (which rewrites the journal) brings it back after the restart.
            try {
                if (journalFile.exists()) journalIo.truncate(journalFile, lengthBefore)
            } catch (_: Exception) {
                journalDirty = true
            }
            throw e
        }
        entries += entry
        last = entry.seq
        publish()
        entry
    }

    override suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean) = locked {
        val oldAddress = address
        val oldBase = base
        val oldSaved = saved
        val oldPending = pending
        address = newWorkingCopy
        base = baseUpToSeq
        if (promoteSaved) {
            saved = baseUpToSeq
            pending = null
        }
        try {
            writeState()
        } catch (e: IOException) {
            // nothing was written (the rename is all or nothing): put the memory back too
            address = oldAddress
            base = oldBase
            saved = oldSaved
            pending = oldPending
            throw e
        }
        publish()
        if (promoteSaved) compact(minOf(base, saved))
    }

    /** Drops every entry after the latest of the base mark, the saved mark and the "saved but not swapped" mark. Moves no mark. */
    override suspend fun discardUnsaved() = locked {
        val keep = discardBound()
        val kept = entries.filter { it.seq <= keep }
        // Disk first: the state (with the highest seq ever given, which is never lowered), then the journal without the dropped lines. Memory changes
        // only after both worked, so a failure leaves memory and disk as they were.
        writeState()
        rewriteJournal(kept)
        entries.clear()
        entries.addAll(kept)
        publish()
    }

    override suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord) = locked {
        val oldFloor = floor
        val oldBase = base
        val oldSaved = saved
        val oldPending = pending
        val oldRecord = record
        floor = maxOf(floor, seq)
        base = 0
        saved = 0
        pending = null
        record = restoredRecord
        try {
            writeState() // the one rename: the floor, both marks, the pending mark and the record change together
        } catch (e: IOException) {
            floor = oldFloor
            base = oldBase
            saved = oldSaved
            pending = oldPending
            record = oldRecord
            throw e
        }
        entries.removeAll { it.seq <= floor }
        last = maxOf(last, floor)
        publish()
        try {
            rewriteJournal() // tidying only: the floor already hides these entries, so a kill here changes nothing
        } catch (_: IOException) {
            // left for the next time
        }
    }

    // ---------------------------------------------------------------- inside

    private suspend fun <T> locked(block: () -> T): T = lock.withLock { withContext(io) { block() } }

    /** The seq a Discard keeps: the latest of the base, saved and "saved but not swapped" marks. */
    private fun discardBound() = maxOf(base, saved, pending ?: 0L)

    private fun publish() {
        // entries up to the "saved but not swapped" mark are in the user's file: they are not offered back and not counted, from Match on
        _unsavedCount.value = entries.count { it.seq > maxOf(saved, pending ?: 0L) }
        // what a Discard drops: the entries after the latest of the three marks (the bound discardUnsaved keeps)
        _discardableCount.value = entries.count { it.seq > discardBound() }
        _lastSeq.value = last
        _base.value = base
        _saved.value = saved
    }

    /** Writes `state` with one rename (made in a temporary file next to it first, forced to disk). */
    private fun writeState() {
        // Never over a state file that was not read: its real marks are unknown, and a rename of the defaults would destroy them (cycle 33).
        if (!stateTrusted) throw IOException("the ledger's state file could not be read, so it is not overwritten")
        directory.mkdirs()
        val text = buildString {
            append(STATE_HEADER).append('\n')
            append("base ").append(base).append('\n')
            append("saved ").append(saved).append('\n')
            append("pending ").append(pending ?: "-").append('\n')
            append("last ").append(maxOf(last, floor)).append('\n')
            append("floor ").append(floor).append('\n')
            append("address ").append(address?.let { URLEncoder.encode(it.path, "UTF-8") } ?: "-").append('\n')
            append("record ").append(record?.sizeBytes ?: "-").append(' ').append(record?.modifiedMillis ?: "-").append(' ').append(record?.sha256 ?: "-")
                .append(' ').append(if (record == null) "none" else "set").append('\n')
        }
        replaceAtomically(stateFile, text.toByteArray(Charsets.UTF_8))
        persistedLast = maxOf(last, floor)
        stateTrusted = true
    }

    /** Rewrites the journal without the entries no longer in memory (a temporary file, then one rename). */
    private fun rewriteJournal(list: List<EditJournalEntry> = entries) {
        if (last > persistedLast && stateTrusted) writeState() // a seq that was given must never be given again, also when the lines that held it are gone
        val text = list.joinToString("") { encode(it) + "\n" }
        if (!journalFile.exists() && text.isEmpty()) return
        // The state with the newest seq is already on disk (above) before the journal is replaced: a kill between the two leaves the old journal and a state
        // that knows every seq ever given, never a journal without lines and a state that forgot their numbers.
        journalIo.replace(journalFile, text.toByteArray(Charsets.UTF_8))
    }

    /** Drops the entries up to [upTo] from the disk and the memory (they are in the base and in the user's file, and are never needed again). */
    private fun compact(upTo: Long) {
        if (upTo <= 0 || entries.none { it.seq <= upTo }) return
        entries.removeAll { it.seq <= upTo }
        try {
            rewriteJournal()
        } catch (_: IOException) {
            // tidying only: the marks already hide these entries
        }
        publish()
    }

    private fun replaceAtomically(target: File, bytes: ByteArray) {
        directory.mkdirs()
        replaceFileAtomically(target, bytes)
    }

    private fun loadState() {
        val lines = try {
            stateFile.readLines(Charsets.UTF_8)
        } catch (_: IOException) {
            stateTrusted = !stateFile.exists() // no file yet is fine; a file that cannot be read is not overwritten by the repair
            return
        }
        if (lines.firstOrNull() != STATE_HEADER) {
            stateTrusted = false
            return
        }
        val seen = HashSet<String>()
        for (line in lines.drop(1)) {
            val parts = line.split(' ')
            // an unknown key (also an empty line) or a key twice is not something this version wrote: the state is not to be trusted (cycle 34, LOW-2)
            if (parts[0] !in REQUIRED_STATE_KEYS || !seen.add(parts[0])) stateTrusted = false
            try {
                when (parts[0]) {
                    "base" -> base = parts[1].toLong()
                    "saved" -> saved = parts[1].toLong()
                    "pending" -> pending = parts[1].takeIf { it != "-" }?.toLong()
                    "last" -> {
                        last = parts[1].toLong()
                        persistedLast = last
                    }
                    "floor" -> floor = parts[1].toLong()
                    "address" -> address = parts[1].takeIf { it != "-" }?.let { File(URLDecoder.decode(it, "UTF-8")) }
                    "record" -> record = if (parts[4] == "set") {
                        OpenRecord(parts[1].takeIf { it != "-" }?.toLong(), parts[2].takeIf { it != "-" }?.toLong(), parts[3].takeIf { it != "-" })
                    } else {
                        null
                    }
                }
            } catch (_: NumberFormatException) {
                stateTrusted = false // a line that does not parse says nothing: its key must not fall back to a default that looks like a real mark
            } catch (_: IndexOutOfBoundsException) {
                stateTrusted = false // a line that is too short
            } catch (_: IllegalArgumentException) {
                stateTrusted = false // an address that cannot be decoded
            }
        }
        // every key below is written by every writeState, so none is optional: a missing one means a mark was lost, and its default would look like a real value
        if (seen != REQUIRED_STATE_KEYS) stateTrusted = false
    }

    private fun loadJournal() {
        val bytes = try {
            journalFile.readBytes()
        } catch (_: IOException) {
            return
        }
        val text = String(bytes, Charsets.UTF_8)
        var damaged = bytes.isNotEmpty() && bytes.last() != '\n'.code.toByte()
        for (line in text.split('\n')) {
            if (line.isEmpty()) continue
            val entry = decode(line)
            if (entry == null) {
                damaged = true // a line cut short by a kill
                continue
            }
            if (entry.seq > floor && entries.none { it.seq == entry.seq }) entries += entry
        }
        entries.sortBy { it.seq }
        last = maxOf(last, floor, entries.maxOfOrNull { it.seq } ?: 0L)
        if (damaged) {
            try {
                rewriteJournal() // so the next line is not glued to the cut one
            } catch (_: IOException) {
                // tried again at the next rewrite
            }
        }
    }

    // ---------------------------------------------------------------- the line format

    private fun encode(entry: EditJournalEntry): String {
        // a checksum at the end tells a whole line from a cut one that happens to parse
        val op = entry.op
        // a line this version could not read is written back exactly as it was read, so it is never lost in a rewrite
        val body = if (op is EditOp.Unreadable) op.line else (listOf(entry.seq.toString(), entry.timeMillis.toString()) + EditOpCodec.tagAndFields(op)).joinToString("	")
        return "$body	${checksum(body)}"
    }

    /**
     * The entry of [line], or null for a line that is not whole. **A wrong checksum is a line cut short by a kill: it is dropped.** A line with a right checksum that this version cannot decode
     * (an unknown tag, a field that does not parse) is a whole line it does not understand: it is **kept** as an [EditOp.Unreadable] under its own seq, so a replay fails and the document opens
     * read-only with the entry kept, and a rewrite of the journal writes it back as it was (WO-17, the reviewer's note on the interface). Only a line with no readable seq and time stays dropped.
     */
    private fun decode(line: String): EditJournalEntry? {
        val cut = line.lastIndexOf('	')
        if (cut < 0) return null
        val body = line.substring(0, cut)
        if (line.substring(cut + 1) != checksum(body)) return null
        val parts = body.split('	')
        if (parts.size < 3) return null
        val seq = parts[0].toLongOrNull() ?: return null
        val time = parts[1].toLongOrNull() ?: return null
        return EditJournalEntry(id, seq, time, EditOpCodec.fromFields(parts.drop(2)) ?: EditOp.Unreadable(body))
    }

    private fun checksum(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(4).joinToString("") { "%02x".format(it) }

    private companion object {
        const val JOURNAL = "journal"
        const val STATE = "state"
        const val STATE_HEADER = "foldmark-ledger 1"

    }
}

/**
 * The keys of the state file. **All are required, none is optional**: `writeState` always writes every one (`pending` and `address` as `-` when there is none,
 * `record` as `none`), so a key that is missing was lost, and a key that is not in this list is not ours. Either makes the state untrusted (cycle 34).
 */
internal val REQUIRED_STATE_KEYS = setOf("base", "saved", "pending", "last", "floor", "address", "record")

/** What [FileEditLedger.openBase] decides: the file a document is opened from. */
sealed interface OpenBase {
    /** The ledger's working copy: open it and replay the journal into it. */
    data class WorkingCopy(val file: File) : OpenBase

    /** The picked file: open it and replay the journal into it (no working copy was ever made, or nothing depends on it). */
    data object PickedFile : OpenBase

    /** The picked file, **without replaying, read-only**: the working copy the journal refers to is gone. */
    data object PickedFileReadOnly : OpenBase
}

/**
 * The journal's file operations, as a seam: the real ledger uses [Default]; a test passes one that fails after a few bytes or cannot truncate, to show what a
 * failed write leaves behind.
 */
interface JournalFileIo {
    /** Appends [bytes] to [file] (made if missing) and forces them to disk. */
    fun append(file: File, bytes: ByteArray)

    /** Cuts [file] back to [length] bytes. */
    fun truncate(file: File, length: Long)

    /** Replaces [file] with [bytes] in one step: a temporary file next to it, forced to disk, then one rename. */
    fun replace(file: File, bytes: ByteArray)

    companion object {
        val Default: JournalFileIo = object : JournalFileIo {
            override fun append(file: File, bytes: ByteArray) {
                FileOutputStream(file, true).use { out ->
                    out.write(bytes)
                    out.fd.sync()
                }
            }

            override fun truncate(file: File, length: Long) {
                java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            }

            override fun replace(file: File, bytes: ByteArray) = replaceFileAtomically(file, bytes)
        }
    }
}

/** Writes [bytes] to a temporary file next to [target], forces them to disk, and renames it over [target] in one step. */
private fun replaceFileAtomically(target: File, bytes: ByteArray) {
    val temp = File(target.parentFile, target.name + ".tmp")
    FileOutputStream(temp).use { out ->
        out.write(bytes)
        out.fd.sync()
    }
    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/**
 * The real [EditLedgers]: one [FileEditLedger] per document id, made once and shared ("the same id always gives the same ledger", so the session and
 * start-up recovery work on one journal). Each document has its own folder under [root], named from a checksum of the id, so any id is safe.
 */
class FileEditLedgers(
    private val root: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : EditLedgers {
    private val ledgers = ConcurrentHashMap<DocumentId, FileEditLedger>()

    override fun forDocument(id: DocumentId): EditLedger = ledgers.computeIfAbsent(id) { FileEditLedger(it, folderOf(it), io = io) }

    /** For tests that play a process death: the ledgers in memory are dropped, so the next one is read from its files. Nothing is deleted. */
    fun dropFromMemory() = ledgers.clear()

    /**
     * Forgets every journal and mark of every document: the objects and the files. For tests and for a "clear all data" that has first made sure
     * nothing is pending (a pending save's marks are never cleared; that rule is the caller's, see INV-1).
     */
    fun clearAll() {
        ledgers.clear()
        root.deleteRecursively()
    }

    /**
     * Forgets the ledger of a document that was RETIRED (one document per file, F-03; cycles 40 to 42): the cached object, and its folder, which is moved in one
     * atomic rename to `<root>-trash/` (never deleted in place). The ledger lives outside the document's own folder (`docs/<id>`), and it names that folder's working copy:
     * left behind, it would make the next open of the same id find "the copy is missing" and open READ-ONLY (the reviewer's MAJ-1 on 9c906b7b).
     *
     * **Nothing is forgotten when there is anything to keep** (technical-approach §5 step 4, rule 4): a state that cannot be trusted, or an entry after its latest mark
     * (unsaved changes), stays exactly as it is, and this says false. True when the ledger is gone (also when it had no folder yet). The caller (`HomeData`) has already
     * made sure the document is not open, is not the remembered one, and has no pending save.
     */
    fun forget(id: DocumentId, confirmedByTheUser: Boolean = false, evenIfItCannotBeRead: Boolean = false): Boolean {
        val ledger = fileLedger(id)
        // [confirmedByTheUser]: the user answered "Remove" to a question that named the unsaved changes (a recovered entry, WO-11): then they go with it. A state that cannot be
        // trusted is never forgotten, whatever was answered: it is the only trace of what the ledger held.
        // [evenIfItCannotBeRead]: a copy of the work was saved and read back, and the user was told the app could not read all of its notes and said Remove (a recovered entry, WO-11)
        if ((!ledger.isTrusted && !evenIfItCannotBeRead) || (ledger.unsavedCount.value > 0 && !confirmedByTheUser)) return false
        val folder = folderOf(id)
        if (folder.exists()) {
            val trash = File(root.parentFile ?: return false, root.name + TRASH_SUFFIX)
            trash.mkdirs()
            var to = File(trash, folder.name)
            var n = 0
            while (to.exists()) to = File(trash, "${folder.name}-${++n}")
            try {
                Files.move(folder.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: IOException) {
                return false // the ledger stays where it is, and is read again from there
            }
        }
        ledgers.remove(id)
        return true
    }

    /**
     * Deletes what [forget] moved into `<root>-trash/` (the sweep calls it with `docs-trash/`, WO-11). What is there was forgotten under rule 4's conditions: a ledger with nothing after its latest
     * mark, or one whose unsaved changes the user was asked about and confirmed (a recovered entry's Remove names them first). A ledger that [forget] refused is never in it.
     */
    fun emptyTrash() {
        val trash = File(root.parentFile ?: return, root.name + TRASH_SUFFIX)
        trash.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    /** When the ledger's files last changed (the last edit, mark or swap), or 0 when it has none: how old a draft is (the 30-day warning). */
    fun lastChangeMillis(id: DocumentId): Long = folderOf(id).walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L

    /** What the document's draft takes on the phone: the size of its ledger's files (the journal of the edits and its marks). 0 when it has none (S-06 "Delete drafts" shows the real total). */
    fun sizeBytes(id: DocumentId): Long = folderOf(id).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** The ledger as its own type, for the code that needs [FileEditLedger.workingCopy]. */
    fun fileLedger(id: DocumentId): FileEditLedger = forDocument(id) as FileEditLedger

    private companion object {
        /** The folder next to [root] that a forgotten ledger is moved into: `edit-ledger` becomes `edit-ledger-trash`. */
        const val TRASH_SUFFIX = "-trash"
    }

    private fun folderOf(id: DocumentId): File {
        val name = MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(root, name)
    }
}
