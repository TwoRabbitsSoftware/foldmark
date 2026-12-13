// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.session.EditLedger
import com.tworabbitssoftware.foldmark.core.session.EditLedgers
import com.tworabbitssoftware.foldmark.core.session.OpenBase
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException

/**
 * A stand-in for the real edit ledger (WO-3 builds that one): it follows the rules written in [EditLedger] and **keeps everything in a file, written
 * whole with a rename**, so a test that kills the app can look at what survived. Every call that the ledger promises to do "in one step" is one write
 * here, which is what the real ledger must do too.
 *
 * The edits themselves are only numbers (the save tests do not need their content).
 */
class FileBackedLedger(private val file: File, private val documentId: DocumentId) : EditLedger {
    private val lock = Any()
    private val seqs = ArrayList<Long>()
    private var pending: Long? = null
    private var record: OpenRecord? = null
    private var address: String? = null
    private var nextSeq = 1L

    private val _unsaved = MutableStateFlow(0)
    private val _discardable = MutableStateFlow(0)
    private val _last = MutableStateFlow(0L)
    private val _base = MutableStateFlow(0L)
    private val _saved = MutableStateFlow(0L)

    /** Test hooks: the next [commitSwap] / [markSavedNotSwapped] / [discardUpTo] throws before it writes anything. */
    @Volatile var failNextCommit = false
    @Volatile var failNextMark = false
    @Volatile var failNextDiscardUpTo = false

    /** Calls in order, for tests. */
    val calls: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    init {
        load()
    }

    private fun load() {
        val kv = KeyValueFile.read(file) ?: return
        seqs.clear()
        seqs.addAll(kv["seqs"].orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toLong() })
        _base.value = kv["base"]?.toLong() ?: 0L
        _saved.value = kv["saved"]?.toLong() ?: 0L
        pending = kv["pending"]?.toLong()
        record = if (kv.containsKey("recSha") || kv.containsKey("recSize") || kv.containsKey("recTime")) {
            OpenRecord(kv["recSize"]?.toLong(), kv["recTime"]?.toLong(), kv["recSha"])
        } else {
            null
        }
        address = kv["address"]
        nextSeq = kv["nextSeq"]?.toLong() ?: ((seqs.maxOrNull() ?: 0L) + 1)
        publish()
    }

    private fun persist() {
        KeyValueFile.write(
            file,
            linkedMapOf(
                "seqs" to seqs.joinToString(","),
                "base" to _base.value.toString(),
                "saved" to _saved.value.toString(),
                "pending" to pending?.toString(),
                "recSize" to record?.sizeBytes?.toString(),
                "recTime" to record?.modifiedMillis?.toString(),
                "recSha" to record?.sha256,
                "address" to address,
                "nextSeq" to nextSeq.toString(),
            ),
        )
    }

    private fun publish() {
        _last.value = nextSeq - 1 // a seq is never used again: it is not lowered by a Discard or a Restore (as the real ledger)
        // entries up to the "saved but not swapped" mark are in the user's file: not counted from Match on (as the real ledger does)
        _unsaved.value = seqs.count { it > maxOf(_saved.value, pending ?: 0L) }
        _discardable.value = seqs.count { it > maxOf(_base.value, _saved.value, pending ?: 0L) }
    }

    /** Where the last committed swap said the working copy is (tests; the frozen interface has no getter). */
    fun committedAddress(): String? = synchronized(lock) { address }

    override fun workingCopy(): File? = synchronized(lock) { address?.let(::File) }

    /** The same rule as the real ledger's `openBase()` (this is a stand-in; `data/save` asks the ledger and repeats no rule of its own). */
    override suspend fun openBase(): OpenBase = synchronized(lock) {
        val hasMarks = _base.value > 0 || _saved.value > 0 || pending != null
        val copy = address?.let(::File) ?: return@synchronized if (hasMarks) OpenBase.PickedFileReadOnly else OpenBase.PickedFile
        when {
            copy.isFile && copy.canRead() -> OpenBase.WorkingCopy(copy)
            hasMarks || seqs.isNotEmpty() -> OpenBase.PickedFileReadOnly
            else -> OpenBase.PickedFile
        }
    }

    override val unsavedCount: StateFlow<Int> get() = _unsaved
    override val discardableCount: StateFlow<Int> get() = _discardable
    override val lastSeq: StateFlow<Long> get() = _last
    override val baseUpToSeq: StateFlow<Long> get() = _base
    override val savedUpToSeq: StateFlow<Long> get() = _saved

    private fun entry(seq: Long) = EditJournalEntry(documentId, seq, 0L, EditOp.AddHighlight(0, emptyList(), 0))

    override suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord): Unit = synchronized(lock) {
        calls += "markSavedNotSwapped($upToSeq)"
        if (failNextMark) {
            failNextMark = false
            throw IOException("the ledger could not be written")
        }
        pending = upToSeq
        this.record = record
        persist()
        publish()
    }

    override suspend fun savedNotSwappedUpTo(): Long? = synchronized(lock) { pending }

    override suspend fun openRecord(): OpenRecord? = synchronized(lock) { record }

    override suspend fun entriesAfterBase(): List<EditJournalEntry> = synchronized(lock) { seqs.filter { it > _base.value }.map(::entry) }

    override suspend fun entriesAfter(seq: Long): List<EditJournalEntry> = synchronized(lock) { seqs.filter { it > seq }.map(::entry) }

    override suspend fun append(op: EditOp): EditJournalEntry = synchronized(lock) {
        val seq = nextSeq++
        seqs += seq
        calls += "append($seq)"
        persist()
        publish()
        entry(seq)
    }

    override suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean): Unit = synchronized(lock) {
        calls += "commitSwap($baseUpToSeq, promote=$promoteSaved)"
        if (failNextCommit) {
            failNextCommit = false
            throw IOException("the ledger could not be written")
        }
        address = newWorkingCopy.path
        _base.value = baseUpToSeq
        if (promoteSaved) {
            _saved.value = baseUpToSeq
            pending = null
        }
        persist()
        publish()
    }

    override suspend fun discardUnsaved(): Unit = synchronized(lock) {
        calls += "discardUnsaved"
        val keep = maxOf(_base.value, _saved.value, pending ?: 0L) // the bound discardableCount and the real ledger use
        seqs.removeAll { it > keep }
        persist()
        publish()
    }

    override suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord): Unit = synchronized(lock) {
        calls += "discardUpTo($seq)"
        if (failNextDiscardUpTo) {
            failNextDiscardUpTo = false
            throw IOException("the ledger could not be written")
        }
        seqs.removeAll { it <= seq }
        _base.value = 0
        _saved.value = 0
        pending = null
        record = restoredRecord
        persist()
        publish()
    }

    /** Adds [count] edits at once (a test standing in for the user's edits). */
    suspend fun addEdits(count: Int) {
        repeat(count) { append(EditOp.AddHighlight(0, emptyList(), 0)) }
    }
}

/** One [FileBackedLedger] per document under [root]; the same id always gives the same object, as [EditLedgers] requires. */
class FileEditLedgers(private val root: File) : EditLedgers {
    private val ledgers = HashMap<String, FileBackedLedger>()

    @Synchronized
    override fun forDocument(id: DocumentId): FileBackedLedger =
        ledgers.getOrPut(id.value) { FileBackedLedger(File(File(root, id.value).apply { mkdirs() }, "ledger.kv"), id) }
}
