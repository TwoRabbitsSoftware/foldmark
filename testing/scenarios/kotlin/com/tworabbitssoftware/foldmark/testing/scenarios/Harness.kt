// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.scenarios

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.EditLedger
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.FileRegistry
import com.tworabbitssoftware.foldmark.data.files.FileSource
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.RegistryEntry
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.data.files.WorkingCopyStore
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.save.DocumentSaver
import com.tworabbitssoftware.foldmark.data.save.OpenPlan
import com.tworabbitssoftware.foldmark.data.save.Patience
import com.tworabbitssoftware.foldmark.data.save.Proof
import com.tworabbitssoftware.foldmark.data.save.SaveEnv
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.StartupFinding
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FileBackedLedger
import com.tworabbitssoftware.foldmark.testing.fakeprovider.StandInEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File

/** Simulates the app being killed at an exact step. An Error, so no `catch (e: Exception)` can swallow it. */
class Crash(message: String) : Error(message)

/**
 * The user's file in a provider that behaves in a chosen way. One implementation is in memory (plain unit tests), one is a documents provider in its own
 * process (emulator tests). The same scenarios run against both.
 */
interface ProviderControl {
    /** The address of the user's file. */
    val address: String
    val io: TargetIo

    /** The bytes of the user's file, read straight from the provider's own store (not through the app's code). */
    fun bytes(): ByteArray
    fun modified(): Long?

    /** How many times the file was opened for writing. */
    fun writeSessions(): Int

    /** Another app replaces the file. */
    fun replaceExternally(bytes: ByteArray, keepTime: Boolean)

    /** The file is gone (deleted or moved) or back. */
    fun setGone(gone: Boolean)

    /** A new empty document the app may write a copy into; returns its address. */
    fun newDocument(name: String): String

    fun bytesOf(address: String): ByteArray

    /** The provider takes writes honestly again (after the "no-restore" or "s1" behaviour). */
    fun allowLaterWrites()
}

/** Records the steps and the deletions of a save and checks INV-1 at every deletion: the user's file must read back as what the proof says. */
class RecordingObserver(private val provider: ProviderControl) : SaveObserver {
    val steps = ArrayList<String>()
    val deletions = ArrayList<String>()
    val violations = ArrayList<String>()

    /** What a save did not fail for (a registry write after a good swap): the app writes these to its log. */
    val notes = ArrayList<String>()

    /** Throw [Crash] when this step is reached (once). */
    @Volatile var crashAt: String? = null

    /** Throw an [IOException] ("No space left on device") when this step is reached (once): a full disk at that moment. */
    @Volatile var failAt: String? = null

    /** Throw [Crash] just before the file with this name is deleted (once). */
    @Volatile var crashBeforeDeleting: String? = null

    /** Throw [Crash] when this many bytes of the copy to the user's file were written. */
    @Volatile var crashAtBytes: Long? = null

    /** Called at every step; a test may look at the state. */
    @Volatile var onStep: ((String) -> Unit)? = null

    /** Called while the copy to the user's file runs, with the bytes written so far (a real-kill test stops the process here). */
    @Volatile var onProgress: ((Long) -> Unit)? = null

    override fun step(name: String) {
        steps += name
        onStep?.invoke(name)
        if (crashAt == name) {
            crashAt = null
            throw Crash("killed at $name")
        }
        if (failAt == name) {
            failAt = null
            throw java.io.IOException("write failed: ENOSPC (No space left on device)")
        }
    }

    override fun note(message: String, error: Throwable?) {
        notes += message
    }

    override fun progress(stage: String, done: Long, total: Long) {
        if (stage == "save-copy") onProgress?.invoke(done)
        val at = crashAtBytes
        if (at != null && stage == "save-copy" && done >= at) {
            crashAtBytes = null
            throw Crash("killed at $done bytes of $stage")
        }
    }

    override fun beforeDelete(file: File, proof: Proof) {
        if (crashBeforeDeleting == file.name) {
            crashBeforeDeleting = null
            throw Crash("killed before deleting ${file.name}")
        }
        deletions += file.name
        when (proof) {
            is Proof.OriginalIntact -> if (proof.which == "old" || proof.which == "new") {
                val actual = Hashing.of(provider.bytes().inputStream()).sha256
                if (actual != proof.sha256) violations += "deleting ${file.name} on a proof of the ${proof.which} version, but the file reads back as $actual"
            }
            is Proof.CopyConfirmed -> Unit
            is Proof.WorkingCopySuperseded -> Unit
            is Proof.NeverNamed -> Unit
        }
    }
}

class MapWorkingCopies : WorkingCopyStore {
    var value: Pair<File, Long>? = null
    override fun current() = value
    override fun set(file: File, seq: Long) {
        value = file to seq
    }
}

/**
 * One document with a user's file in a [ProviderControl], a stand-in engine, a file-backed ledger and a [DocumentSaver]. [restart] builds everything again
 * over the same files, which is what a new run of the app sees.
 */
class Harness(
    private val root: File,
    val provider: ProviderControl,
    val original: ByteArray,
    repaired: Boolean = false,
    private val patience: Patience = Patience(quietMillis = 400, timeoutMillis = 8_000, pollMillis = 20),
    /** True: the session uses the real ledger of `core/session` ([FileEditLedger], as the app does). False: the stand-in [FileBackedLedger], which can also be made to fail. */
    val realLedger: Boolean = false,
) {
    /** Set before the first open: the session gets the stub edit layer of production until WO-3 lands (every call says "not implemented yet"). */
    var stubLedger: Boolean = false

    /** The next write of the file registry's working copy fails (a full disk at that moment). */
    @Volatile var failWorkingCopySet: Boolean = false

    val address: String = provider.address
    val io: TargetIo = provider.io
    val id = DocumentId("doc-Cacak")
    val dirs = DocumentDirs(File(root, "doc"))
    private val ledgerFile = File(root, "ledger/ledger.kv")
    val registry = FileRegistry(File(root, "registry"))
    val observer = RecordingObserver(provider)
    var freeSpace: Long = Long.MAX_VALUE

    /** The file came from "Open with" or share: Save is never attempted over it. */
    var arrival = false
    private val repairedNames = if (repaired) setOf("*") else emptySet()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var engine = StandInEngine(repairedNames = repairedNames)
    private var fakeLedger = FileBackedLedger(ledgerFile, id)
    private var realLedgerObject: FileEditLedger? = if (realLedger) FileEditLedger(id, File(root, "ledger-real")) else null

    /** The ledger the session uses: the real one or the stand-in. */
    val ledger: EditLedger get() = realLedgerObject ?: fakeLedger

    /** The state file of the REAL ledger (tests that damage it; only with `realLedger = true`). */
    fun realLedgerStateFile(): File = File(root, "ledger-real/state")

    /** The stand-in ledger, for a test that needs its fault injection or its call list; the test is skipped in a run with the real ledger. */
    val fake: FileBackedLedger
        get() {
            org.junit.Assume.assumeTrue("needs the stand-in ledger (fault injection or its call list)", !realLedger)
            return fakeLedger
        }
    lateinit var session: DocumentSession
    lateinit var saver: DocumentSaver
    /** The working copy the registry names; it survives the process, so a real kill can be checked in a new process. */
    val workingCopies: WorkingCopyStore get() = registry.workingCopyStore(id)

    private fun env() = SaveEnv(io, { freeSpace }, observer, patience = patience)

    private fun build() {
        session = DocumentSession(id, engine, scope, null, retryDelayMillis = 10, edits = if (stubLedger) EditLedger.NotBuiltYet else ledger)
        val store = workingCopies
        val failing = object : WorkingCopyStore {
            override fun current() = store.current()
            override fun set(file: File, seq: Long) {
                if (failWorkingCopySet) {
                    failWorkingCopySet = false
                    throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                }
                store.set(file, seq)
            }
        }
        saver = DocumentSaver(id, dirs, session, env(), failing, { address }, { registry.entry(id)?.openRecord }, readOnlyOrigin = { arrival })
    }

    /** The first half of the first open: copies the user's file into a working copy and notes it, with its record, in the registry. Nothing is opened. */
    fun makeWorkingCopy(withChecksum: Boolean = true): File {
        dirs.ensure()
        val copy = File(dirs.work, "work-s0-1.pdf")
        val digest = io.openRead(address).use { input -> copy.outputStream().use { Hashing.copyAndHash(input, it) } }
        val meta = io.meta(address)!!
        registry.put(
            RegistryEntry(
                id, DocumentIdentity.of(address), address, "Cacak.pdf",
                OpenRecord(meta.sizeBytes, meta.modifiedMillis, if (withChecksum) digest.sha256 else null), copy.path, 0,
            ),
        )
        return copy
    }

    /** The first open: copies the user's file into a working copy, notes its record, opens it. */
    suspend fun openDocument(withChecksum: Boolean = true): File {
        val copy = makeWorkingCopy(withChecksum)
        build()
        // as the app does: the plan records the working copy in the ledger before the engine opens it
        val plan = saver.prepareOpen()!!
        check(plan.file == copy) { "the plan named ${plan.file}, not the copy just made" }
        session.open(FileSource(copy), null)
        session.attachWorkingCopy(copy)
        return copy
    }

    /** A new run of the app: new engine, session, ledger object and saver, the same files. Opens the working copy the plan names. */
    suspend fun restart(open: Boolean = true) {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        engine = StandInEngine(repairedNames = repairedNames)
        fakeLedger = FileBackedLedger(ledgerFile, id)
        if (realLedger) realLedgerObject = FileEditLedger(id, File(root, "ledger-real"))
        build()
        if (open) {
            openFrom(saver.prepareOpen()!!)
        }
    }

    /**
     * A new run of the app that opens the document READ-ONLY and unreplayed (the session could not put the journal into the file, or its working copy is
     * gone): step 4 first, then the registry's or the ledger's working copy, opened the way the app opens a read-only document.
     */
    suspend fun startUpReadOnly(): StartupFinding {
        restart(open = false)
        val finding = if (saver.hasLeftoverJournal()) saver.recoverAtStart() else StartupFinding.None
        val plan = saver.prepareOpen()!!
        val file = plan.file ?: error("the plan has no working copy: use startUp, which opens the picked file read-only")
        session.open(FileSource(file), null, replayJournal = false)
        session.attachWorkingCopy(file)
        saver.finishOpen(plan)
        return finding
    }

    /**
     * A new run of the app whose working copy is missing (the ledger has entries or marks): the app's read-only branch. The document KEEPS its saver: step 4
     * runs in its read-only mode (nothing marked, swapped, adopted or deleted), the picked file opens read-only and unreplayed, and the status line and D-17
     * look at the journal again.
     */
    suspend fun startUpMissingCopy(): StartupFinding {
        restart(open = false)
        val finding = if (saver.hasLeftoverJournal()) saver.recoverAtStart(readOnly = true) else StartupFinding.None
        val plan = saver.prepareOpen()!!
        check(plan.readOnlyPicked) { "the working copy is not missing: the plan names ${plan.file}" }
        openFrom(plan)
        saver.refreshPending()
        return finding
    }

    /**
     * A new run of the app with the app's own order (FoldmarkApp.openDocument): step 4 for a leftover journal first, then which file to open, then the
     * open, then the adoption of a confirmed new version and the sweep. Returns what step 4 found.
     */
    suspend fun startUp(): StartupFinding {
        restart(open = false)
        val finding = if (saver.hasLeftoverJournal()) saver.recoverAtStart() else StartupFinding.None
        openFrom(saver.prepareOpen()!!)
        return finding
    }

    /**
     * Opens what the plan says, as the app does: the working copy it names (then the adoption of a confirmed new version and the sweep), or - when the
     * plan has no file - the picked file, read-only and unreplayed (a copy of its bytes stands in for the picked file here).
     */
    suspend fun openFrom(plan: OpenPlan) {
        val file = plan.file
        if (file == null) {
            val picked = File(root, "picked-read-only.pdf").also { it.writeBytes(provider.bytes()) }
            session.open(FileSource(picked), null, replayJournal = false)
            return
        }
        session.open(FileSource(file), null)
        session.attachWorkingCopy(file)
        saver.finishOpen(plan)
    }

    fun close() {
        scope.cancel()
    }

    // ---- looking at things

    fun targetDigest(): Digest = Hashing.of(provider.bytes().inputStream())
    fun originalDigest(): Digest = Hashing.of(original.inputStream())
    fun journalExists() = dirs.journalFile.exists()
    fun backupExists() = dirs.backupFile.exists()
    fun workFiles(): List<String> = dirs.work.listFiles().orEmpty().map { it.name }.sorted()

    /** Where a test leaves the files it made, for `check-pdf.ps1` (set by the emulator run; null in plain unit tests). */
    var evidenceDir: File? = null

    /** Leaves [bytes] as evidence. With [prefixOf], the file must start with those bytes (an incremental save only appends). */
    fun keep(label: String, bytes: ByteArray, prefixOf: ByteArray? = null) {
        val dir = evidenceDir ?: return
        dir.mkdirs()
        File(dir, "$label.pdf").writeBytes(bytes)
        if (prefixOf != null) File(dir, "$label.prefix-of.pdf").writeBytes(prefixOf)
    }

    /** Stands for one edit of the annotation core (WO-17): [op] is written to the real journal as it is, and the engine counts one more edit. Needs [realLedger]. */
    suspend fun editWith(op: EditOp) {
        engine.addEdits(engine.lastHandle!!)
        realLedgerObject!!.append(op)
    }

    /** Stands for the user's edits: they live in the engine and in the ledger. */
    suspend fun edit(count: Int = 1) {
        repeat(count) {
            engine.addEdits(engine.lastHandle!!)
            if (realLedger) realLedgerObject!!.append(EditOp.AddHighlight(0, emptyList(), 0)) else fakeLedger.addEdits(1)
        }
    }
}

/**
 * True: builder-1's `m1c-ledger-fixes` (INT-A, LOW-1 and the refusal of `swapBase` while read-only, in `core/session`) is in `main` and merged here, so the tests
 * that need it run. (It was false while they could not.)
 */
const val M1C_LEDGER_FIXES_MERGED = true
