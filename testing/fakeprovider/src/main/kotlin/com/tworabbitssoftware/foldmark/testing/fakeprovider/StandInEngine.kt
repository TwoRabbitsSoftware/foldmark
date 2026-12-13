// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import android.graphics.Bitmap
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.PrivateFileSource
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File

/**
 * An engine for the save tests with a **working** `writeNewVersion` (WO-2 needs one; the real one is WO-3's). It reads and writes real files, so the PDFs it
 * leaves can be checked with qpdf and Poppler. It does not draw pages.
 *
 * - It opens only a [PrivateFileSource] (a private file); the file is the handle's base.
 * - [addEdits] stands for edits made in the open document: they live only in this object until `writeNewVersion` writes them.
 * - `writeNewVersion` appends an incremental update to the base (so the new version **starts with the base's bytes**, `incremental = true`), or rewrites
 *   the whole file when the document was repaired or [nextWriteIsFullRewrite] is set.
 * - Failures can be injected: [failNextWrite], [dieDuringNextWrite].
 */
class StandInEngine(
    private val pages: Int = 3,
    /** Files (by name) that count as repaired when opened. */
    private val repairedNames: Set<String> = emptySet(),
) : PdfEngine {
    private class Doc(val base: File, val repaired: Boolean, var edits: Int = 0)

    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8)
    override val events: Flow<EngineEvent> = _events

    private val docs = HashMap<Long, Doc>()
    private var next = 1L
    private var epoch = 1L
    private var dead = false

    @Volatile var openCalls = 0
    @Volatile var writeCalls = 0

    /** The handle of the document opened last (the live one after a swap). */
    @Volatile var lastHandle: DocumentHandle? = null

    /** The next `writeNewVersion` throws this. */
    @Volatile var failNextWrite: WriteFailure? = null

    /** The next `writeNewVersion` dies: the engine process "stops" in the middle. */
    @Volatile var dieDuringNextWrite = false

    @Volatile var nextWriteIsFullRewrite = false

    /** Called at the start of every `writeNewVersion` (a test looks at the saver's state while the session's `runSave` is running). */
    @Volatile var onWrite: (() -> Unit)? = null

    /** The next `writeNewVersion` leaves a cut-off file and claims success: the check inside the call must catch it. */
    @Volatile var nextWriteIsBroken = false

    /** When set, `open` fails for a file with this name (a swap to it fails). */
    @Volatile var refuseOpeningName: String? = null

    /** The files the open documents are based on, for tests. */
    fun baseOf(handle: DocumentHandle): File? = docs[handle.id and 0xFFFFFFFFL]?.base

    /** Stands for the user's edits in the open document. */
    fun addEdits(handle: DocumentHandle, count: Int = 1) {
        docs.getValue(handle.id and 0xFFFFFFFFL).edits += count
    }

    /** The engine process dies: every handle becomes invalid and a Died event is sent. */
    suspend fun kill() {
        dead = true
        docs.clear()
        _events.emit(EngineEvent.Died(epoch))
    }

    private fun handleOf(n: Long) = DocumentHandle((epoch shl 32) or n)

    private fun docOf(handle: DocumentHandle): Doc {
        if (dead || (handle.id ushr 32) != epoch) throw EngineDiedException(handle.id ushr 32)
        return docs[handle.id and 0xFFFFFFFFL] ?: throw java.io.IOException("no such document")
    }

    override suspend fun open(source: FdProvider, password: String?): OpenResult {
        openCalls++
        if (dead) {
            dead = false
            epoch++
        }
        val file = (source as? PrivateFileSource)?.file ?: return OpenResult.Failed(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.Unknown)
        if (!file.isFile) return OpenResult.Failed(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.NotFound)
        if (refuseOpeningName == file.name) return OpenResult.Failed(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.Damaged)
        val handle = next++
        val repaired = file.name in repairedNames || repairedNames.contains("*")
        docs[handle] = Doc(file, repaired)
        val opened = handleOf(handle)
        lastHandle = opened
        return OpenResult.Opened(opened, pages, wasRepaired = repaired, epoch = epoch)
    }

    override suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize {
        docOf(handle)
        return PageSize(595f, 842f)
    }

    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap = throw NotImplementedYet("StandInEngine.renderTile")

    override suspend fun close(handle: DocumentHandle) {
        if (!dead && (handle.id ushr 32) == epoch) docs.remove(handle.id and 0xFFFFFFFFL)
    }

    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult {
        writeCalls++
        onWrite?.invoke()
        val doc = docOf(handle)
        failNextWrite?.let {
            failNextWrite = null
            throw WriteFailedException(it)
        }
        if (dieDuringNextWrite) {
            dieDuringNextWrite = false
            pendingFile.writeBytes(ByteArray(10))
            kill()
            throw EngineDiedException(epoch)
        }
        val base = doc.base.readBytes()
        val full = doc.repaired || nextWriteIsFullRewrite
        nextWriteIsFullRewrite = false
        val bytes = if (full) {
            TestPdf.build(label = "Čačak Ćuprija Đurđevdan Šabac Žabalj", pages = pages, padBytes = 0).let { fresh ->
                TestPdf.appendUpdate(fresh, doc.edits.coerceAtLeast(1), "full") ?: fresh
            }
        } else {
            TestPdf.appendUpdate(base, doc.edits.coerceAtLeast(1)) ?: throw WriteFailedException(WriteFailure.Io)
        }
        val written = if (nextWriteIsBroken) bytes.copyOf(bytes.size / 2).also { nextWriteIsBroken = false } else bytes
        pendingFile.parentFile?.mkdirs()
        pendingFile.writeBytes(written)
        val digest = Hashing.of(pendingFile)
        // the check inside the call: a second look at the written file
        val ok = TestPdf.looksComplete(pendingFile.readBytes())
        return WriteResult(digest.sizeBytes, digest.sha256, incremental = !full, reopenedOk = ok)
    }

    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null

    override fun shutdown() {
        docs.clear()
    }
}
