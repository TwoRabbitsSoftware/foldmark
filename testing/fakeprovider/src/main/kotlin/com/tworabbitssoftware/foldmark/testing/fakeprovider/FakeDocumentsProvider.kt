// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile

/** Names and files of the fake documents; shared by the provider (its own process) and the tests (the app's process). */
object FakeDocs {
    fun authority(packageName: String) = "$packageName.fake"

    /** A document id is `<behaviour>~<token>`; the behaviour is one of [behaviours]. */
    fun behaviourOf(id: String) = id.substringBefore('~')

    val behaviours = listOf(
        "normal", "w-no-trunc", "readonly", "refuse-wt", "stubborn", "stubborn-bigger", "no-seek", "slow",
        "no-size-no-mtime", "size-zero", "size-zero-stalls", "replaced", "s1", "no-restore", "dies", "refuse-wt-w-cuts", "refuse-all", "own-columns",
    )

    /** How long `size-zero-stalls` keeps a read opening waiting. */
    const val STALL_MILLIS = 20_000L

    fun file(filesDir: File, id: String) = File(File(filesDir, "fake").apply { mkdirs() }, "$id.bin")
    fun marker(filesDir: File, id: String, suffix: String) = File(file(filesDir, id).path + suffix)

    /** The name the provider gives a document: the one a test chose (a `.name` file next to the document), else "<id>.pdf" as every document has always been called. */
    fun displayNameOf(filesDir: File, id: String): String = marker(filesDir, id, ".name").let { if (it.exists()) it.readText() else "$id.pdf" }
}

/**
 * A fake file provider that runs in its own process (`:provider`) and behaves like the bad real-world cases, ported from spike B1 and P3e. The behaviour is
 * chosen by the start of the document id:
 *
 * - `normal`: honest.
 * - `w-no-trunc`: mode `w` does NOT truncate, `wt` does.
 * - `readonly`: `FLAG_SUPPORTS_WRITE` is not set, writes are refused.
 * - `refuse-wt`: `wt` is refused; `w` works, does not truncate on open, and the file can be truncated afterwards.
 * - `refuse-wt-w-cuts`: `wt` is refused; `w` EMPTIES the file when it is opened (a common custom provider), and the file can be cut on that descriptor.
 *   A writer that cuts the file by opening it again in `w` empties it and fills it with zeros.
 * - `refuse-all`: says it can be written, and refuses every way of opening it for writing (no byte can reach the file).
 * - `own-columns`: answers queries like a FileProvider: only the name and the size, whatever columns were asked, in its own order.
 * - `stubborn`, `stubborn-bigger`: `wt` is refused; `w` gives a pipe that does not truncate and cannot be truncated afterwards.
 * - `no-seek`: reads give a pipe (cannot seek).
 * - `slow`: writes give a pipe copied slowly (30 ms per 64 KB), so the file keeps changing after the caller closed it.
 * - `no-size-no-mtime`: the size and the modified time are not given.
 * - `size-zero`: the size is reported as 0 whatever the file holds (a cloud provider whose file is not downloaded yet).
 * - `size-zero-stalls`: as `size-zero`, and opening the file for READING does not return for [FakeDocs.STALL_MILLIS] (a provider that is waiting for the network); writing is honest.
 * - `replaced`: honest (the tests replace its bytes from outside).
 * - `s1`: the first write session keeps only the first 100,000 bytes; every later write session is refused.
 * - `no-restore`: the first write session is honest; later ones are accepted and silently dropped.
 * - `dies`: the provider process kills itself 50,000 bytes into the first write session.
 *
 * Every write opening is counted in a `.wcnt` file next to the document.
 */
class FakeDocumentsProvider : DocumentsProvider() {
    private companion object {
        val DOC_COLS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
        )
    }

    private fun root(): File = context!!.filesDir

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID))

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val f = FakeDocs.file(root(), documentId)
        if (!f.exists() || FakeDocs.marker(root(), documentId, ".gone").exists()) throw FileNotFoundException(documentId)
        val behaviour = FakeDocs.behaviourOf(documentId)
        if (behaviour == "own-columns") {
            // the size first, then the name: not the order asked, and no modified time and no flags
            return MatrixCursor(arrayOf("_size", "_display_name")).also { it.addRow(arrayOf<Any?>(f.length(), FakeDocs.displayNameOf(root(), documentId))) }
        }
        val c = MatrixCursor(projection ?: DOC_COLS)
        val flags = (if (behaviour == "readonly") 0 else Document.FLAG_SUPPORTS_WRITE) or Document.FLAG_SUPPORTS_DELETE
        val hide = behaviour == "no-size-no-mtime"
        val row = c.newRow()
        for (col in c.columnNames) {
            row.add(
                col,
                when (col) {
                    Document.COLUMN_DOCUMENT_ID -> documentId
                    Document.COLUMN_MIME_TYPE -> "application/pdf"
                    Document.COLUMN_DISPLAY_NAME -> FakeDocs.displayNameOf(root(), documentId)
                    Document.COLUMN_LAST_MODIFIED -> if (hide) null else f.lastModified()
                    Document.COLUMN_FLAGS -> flags
                    Document.COLUMN_SIZE -> if (hide) null else if (behaviour == "size-zero" || behaviour == "size-zero-stalls") 0L else f.length() // "size-zero": a cloud provider that reports 0 for a file that has content
                    else -> null
                },
            )
        }
        return c
    }

    /** A document the app made through the picker and then did not use (an empty copy that could not be written) is deleted by the app: a test sees it gone. */
    override fun deleteDocument(documentId: String) {
        FakeDocs.file(root(), documentId).delete()
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: DOC_COLS)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = FakeDocs.file(root(), documentId)
        if (!f.exists() || FakeDocs.marker(root(), documentId, ".gone").exists()) throw FileNotFoundException(documentId)
        val behaviour = FakeDocs.behaviourOf(documentId)
        val write = mode.contains('w') || mode.contains('a')
        val trunc = mode.contains('t')
        if (!write && behaviour == "size-zero-stalls") Thread.sleep(FakeDocs.STALL_MILLIS)
        if (!write) return if (behaviour == "no-seek") pipeRead(f) else ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))

        // refusals come before the session is counted
        if (behaviour == "readonly" || behaviour == "refuse-all") throw FileNotFoundException("the document cannot be opened for writing")
        if ((behaviour == "refuse-wt" || behaviour == "refuse-wt-w-cuts" || behaviour.startsWith("stubborn")) && trunc) {
            throw IllegalArgumentException("Unsupported mode: $mode")
        }
        val n = nextSession(f, behaviour)
        if (behaviour == "s1" && n >= 2) throw FileNotFoundException("refused after the first write")
        count(f)
        return when {
            behaviour == "s1" -> pipeWrite(f, truncate = trunc, delayMs = 0, limit = 100_000L)
            behaviour == "no-restore" && n >= 2 -> pipeWrite(f, truncate = false, delayMs = 0, discard = true)
            behaviour == "dies" && n == 1 -> pipeWrite(f, truncate = trunc, delayMs = 0, dieAfter = 50_000L)
            behaviour == "refuse-wt" ->
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE)
            behaviour == "refuse-wt-w-cuts" ->
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
            behaviour.startsWith("stubborn") -> pipeWrite(f, truncate = false, delayMs = 0)
            behaviour == "slow" -> pipeWrite(f, truncate = trunc, delayMs = 30)
            behaviour == "w-no-trunc" ->
                ParcelFileDescriptor.open(
                    f,
                    ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or (if (trunc) ParcelFileDescriptor.MODE_TRUNCATE else 0),
                )
            else -> ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
        }
    }

    /** Which write session this is (1, 2, ...), or -1 when the document was marked healthy (honest from then on). */
    private fun nextSession(f: File, behaviour: String): Int {
        if (behaviour != "s1" && behaviour != "no-restore" && behaviour != "dies") return 1
        val c = File(f.path + ".cnt")
        if (c.exists() && c.readText().trim() == "healthy") return -1
        val n = (if (c.exists()) c.readText().trim().toInt() else 0) + 1
        c.writeText(n.toString())
        return n
    }

    private fun count(f: File) {
        val c = File(f.path + ".wcnt")
        c.writeText(((if (c.exists()) c.readText().trim().toInt() else 0) + 1).toString())
    }

    /** Gives the caller a pipe and copies what arrives into the file at offset 0, slowly if asked. A killed caller just ends the stream. */
    private fun pipeWrite(f: File, truncate: Boolean, delayMs: Long, limit: Long = Long.MAX_VALUE, discard: Boolean = false, dieAfter: Long = Long.MAX_VALUE): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createReliablePipe()
        val raf = RandomAccessFile(f, "rw")
        if (truncate && !discard) raf.setLength(0)
        Thread {
            try {
                ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { ins ->
                    val b = ByteArray(65536)
                    var written = 0L
                    while (true) {
                        val r = ins.read(b)
                        if (r < 0) break
                        if (!discard && written < limit) raf.write(b, 0, minOf(r.toLong(), limit - written).toInt())
                        written += r
                        if (written >= dieAfter) Process.killProcess(Process.myPid())
                        if (delayMs > 0) Thread.sleep(delayMs)
                    }
                }
            } catch (_: java.io.IOException) {
                // the caller went away (killed): the stream just ends
            } finally {
                raf.close()
            }
        }.start()
        return pipe[1]
    }

    private fun pipeRead(f: File): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createReliablePipe()
        Thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out -> f.inputStream().use { it.copyTo(out, 65536) } }
            } catch (_: Exception) {
            }
        }.start()
        return pipe[0]
    }
}
