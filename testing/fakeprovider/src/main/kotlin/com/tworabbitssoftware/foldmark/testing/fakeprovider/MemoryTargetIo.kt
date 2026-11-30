// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.data.files.TargetMeta
import com.tworabbitssoftware.foldmark.data.files.WriteSink
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * A file provider in memory for plain unit tests, with the same bad behaviours as the real fake provider (`FakeDocumentsProvider`, which runs in its own
 * process for the emulator tests): it can refuse a mode, not truncate, cut a write short, drop later writes, write slowly, hide its size and time, or be gone.
 */
class MemoryTargetIo : TargetIo {
    class Doc(@Volatile var bytes: ByteArray, @Volatile var modified: Long = 1_700_000_000_000L) {
        @Volatile var readOnly = false
        @Volatile var refuseWt = false
        @Volatile var refuseW = false

        /** Whether plain `"w"` cuts the file when it opens. */
        @Volatile var wTruncates = true

        /** Whether an explicit truncate after a `"w"` write works. */
        @Volatile var truncateWorks = true

        /** Milliseconds between the chunks a slow provider makes visible after the stream closed (0 = at once). */
        @Volatile var slowChunkMillis = 0L

        /** The first write session keeps only this many bytes (a cut-off copy). */
        @Volatile var firstWriteLimit: Long? = null

        /** Write sessions after the first are refused (S1) or accepted and dropped. */
        @Volatile var laterWrites = Later.Honest

        @Volatile var hideSizeAndTime = false
        @Volatile var gone = false
        @Volatile var writeSessions = 0
        @Volatile var readsFail = false
    }

    enum class Later { Honest, Refuse, Drop }

    val docs = HashMap<String, Doc>()

    @Synchronized
    fun add(address: String, bytes: ByteArray): Doc = Doc(bytes).also { docs[address] = it }

    fun doc(address: String): Doc = docs.getValue(address)

    /** The file as another app would leave it: new bytes, and the old modified time kept or moved. */
    fun replaceExternally(address: String, bytes: ByteArray, keepTime: Boolean) {
        val d = doc(address)
        d.bytes = bytes
        if (!keepTime) d.modified += 5_000
    }

    /** A provider with one of the behaviours of the plan's list (technical-approach section 5, WO-2 step 2). */
    fun addPreset(address: String, preset: String, bytes: ByteArray): Doc {
        val d = add(address, bytes)
        when (preset) {
            "normal" -> Unit
            "w-no-trunc" -> d.wTruncates = false
            "readonly" -> d.readOnly = true
            "refuse-wt" -> {
                d.refuseWt = true
                d.wTruncates = false // plain "w" does not cut the file here: the writer must truncate explicitly
            }
            "refuse-wt-w-cuts" -> {
                d.refuseWt = true
                d.wTruncates = true // a common custom provider: "wt" is refused, and "w" empties the file when it is OPENED (so a second open empties it again)
            }
            "refuse-all" -> {
                d.refuseWt = true
                d.refuseW = true // says it can be written (FLAG_SUPPORTS_WRITE) and refuses every way of opening it
            }
            "stubborn", "stubborn-bigger" -> {
                d.refuseWt = true
                d.wTruncates = false
                d.truncateWorks = false
            }
            "slow" -> d.slowChunkMillis = 15
            "no-size-no-mtime" -> d.hideSizeAndTime = true
            "replaced" -> Unit
            "s1" -> {
                d.firstWriteLimit = 100_000L
                d.laterWrites = Later.Refuse
            }
            "no-restore" -> d.laterWrites = Later.Drop
            else -> error("unknown preset $preset")
        }
        return d
    }

    override fun meta(address: String): TargetMeta? {
        val d = synchronized(this) { docs[address] } ?: return null
        if (d.gone) return null
        return TargetMeta(
            sizeBytes = if (d.hideSizeAndTime) null else d.bytes.size.toLong(),
            modifiedMillis = if (d.hideSizeAndTime) null else d.modified,
            supportsWrite = !d.readOnly,
            displayName = address.substringAfterLast('/'),
        )
    }

    override fun openRead(address: String): InputStream {
        val d = synchronized(this) { docs[address] } ?: throw FileNotFoundException(address)
        if (d.gone || d.readsFail) throw FileNotFoundException(address)
        return ByteArrayInputStream(d.bytes)
    }

    override fun openWrite(address: String, mode: String): WriteSink {
        val d = synchronized(this) { docs[address] } ?: throw FileNotFoundException(address)
        if (d.gone || d.readOnly) throw IOException("the provider refuses writes")
        if (mode == "wt" && d.refuseWt) throw IOException("mode wt refused")
        if (mode == "w" && d.refuseW) throw IOException("mode w refused")
        val n = synchronized(d) { ++d.writeSessions }
        if (n >= 2 && d.laterWrites == Later.Refuse) throw IOException("refused after the first write")
        val truncates = mode == "wt" || d.wTruncates
        val discardThis = n >= 2 && d.laterWrites == Later.Drop
        if (truncates && !discardThis) d.bytes = ByteArray(0)
        val limit = if (n == 1) d.firstWriteLimit ?: Long.MAX_VALUE else Long.MAX_VALUE
        val discard = n >= 2 && d.laterWrites == Later.Drop
        return object : WriteSink {
            private val buffer = ByteArrayOutputStream()
            private var committed = false
            private var trimSize: Long? = null

            override fun write(buffer: ByteArray, offset: Int, length: Int) = this.buffer.write(buffer, offset, length)

            /** The cut is made on this session's own descriptor: it is applied when the session's bytes land, never by opening the file again. */
            override fun trimTo(size: Long): Boolean {
                if (!d.truncateWorks || d.gone) return false
                trimSize = size
                return true
            }

            override fun finish() {}

            override fun close() {
                if (committed) return
                committed = true
                if (discard) return
                val data = buffer.toByteArray().let { if (it.size > limit) it.copyOf(limit.toInt()) else it }
                commit(d, data)
                trimSize?.let { size -> synchronized(this@MemoryTargetIo) { d.bytes = d.bytes.copyOf(size.toInt()) } }
            }
        }
    }

    /** Overlays [data] on the start of the file; a longer old file keeps its tail. Slow providers make it visible in chunks, after the caller moved on. */
    private fun commit(d: Doc, data: ByteArray) {
        if (d.slowChunkMillis <= 0) {
            applyAt(d, data, data.size)
            return
        }
        Thread {
            var done = 0
            val chunk = 32 * 1024
            while (done < data.size) {
                done = minOf(data.size, done + chunk)
                applyAt(d, data, done)
                try {
                    Thread.sleep(d.slowChunkMillis)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.start()
    }

    @Synchronized
    private fun applyAt(d: Doc, data: ByteArray, upTo: Int) {
        val old = d.bytes
        val out = ByteArray(maxOf(old.size, upTo))
        System.arraycopy(old, 0, out, 0, old.size)
        System.arraycopy(data, 0, out, 0, upTo)
        d.bytes = out
        d.modified += 1
    }
}
