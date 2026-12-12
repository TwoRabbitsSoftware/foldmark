// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The answer of the changed-elsewhere check (technical-approach section 5, step 6). */
internal enum class Elsewhere { Unchanged, Changed, CantTell }

/**
 * How a write ended: [mode] is the mode that worked ("wt" or "w"), or null with the reasons in [why]. [touched] is false only when **no write
 * session was ever opened**: the user's file was not touched at all (a provider that refuses every mode, or a source that cannot be read).
 */
internal class WriteResultInfo(val mode: String?, val why: String, val touched: Boolean = true, val sourceGone: Boolean = false, val noSpace: Boolean = false)

/**
 * Everything `data/save` does to the user's file, blocking (call it from an IO dispatcher). Writes use `"wt"`, else `"w"` plus an explicit truncate,
 * never plain `"w"` alone (it does not truncate on Android 10 and 17); every write is followed by a patient read-back.
 *
 * Nothing here deletes anything.
 */
internal class TargetOps(
    private val io: TargetIo,
    private val observer: SaveObserver,
    private val patience: Patience,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The checksum and size of the file as the provider gives it now. Throws [IOException] when it cannot be read. */
    @Throws(IOException::class)
    fun digestOf(address: String): Digest = io.openRead(address).use { Hashing.of(it) }

    /** Copies the file's bytes into [destination] and returns their digest, in one pass. */
    @Throws(IOException::class)
    fun copyToFile(address: String, destination: File): Digest {
        destination.parentFile?.mkdirs()
        // The copy is synced before anything (the journal) names it as a complete version.
        return io.openRead(address).use { input ->
            FileOutputStream(destination).use { out -> Hashing.copyAndHash(input, out).also { out.flush(); out.fd.sync() } }
        }
    }

    /** True if the file can be read. */
    fun readable(address: String): Boolean = try {
        digestOf(address)
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Writes [source] over the file and waits until the file reads back as [expected].
     *
     * **The source is opened and checked before the target is opened at all**: opening the target in `"wt"` empties it, so a source that cannot be
     * read (a backup that is gone) must be found out first. In `"w"` the file is cut to its size **on the same descriptor that was just written**,
     * never by opening it again.
     */
    fun writeVerified(address: String, source: File, expected: Digest, stage: String, onChecking: () -> Unit = {}): WriteResultInfo {
        var used: String? = null
        var why = ""
        var touched = false
        var noSpace = false
        for (mode in listOf("wt", "w")) {
            val input = try {
                if (!source.isFile) throw IOException("the source file is gone")
                source.inputStream()
            } catch (e: IOException) {
                return WriteResultInfo(null, why + "the source cannot be read (${e.javaClass.simpleName}); the target was not touched", touched, sourceGone = true)
            }
            val sink = try {
                io.openWrite(address, mode)
            } catch (e: Exception) {
                input.close()
                why += "$mode refused (${e.javaClass.simpleName}); "
                continue
            }
            touched = true
            try {
                sink.use { s ->
                    input.use {
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            s.write(buffer, 0, read)
                            done += read
                            observer.progress(stage, done, expected.sizeBytes)
                        }
                    }
                    if (mode == "w" && !s.trimTo(expected.sizeBytes)) why += "trim failed; "
                    s.finish()
                }
                used = mode
                break
            } catch (e: Exception) {
                why += "$mode write failed (${e.javaClass.simpleName}); "
                if (e.toFailReason() == FailReason.NoSpace) noSpace = true // the phone was full while writing (cycle keep-a-copy: Save a copy says so)
            }
        }
        if (used == null) return WriteResultInfo(null, why, touched, noSpace = noSpace)
        onChecking()
        val (ok, note) = awaitTarget(address, expected)
        return if (ok) WriteResultInfo(used, why) else WriteResultInfo(null, why + note)
    }

    /**
     * A provider may keep writing after the stream is closed (cloud and pipe-based providers do), so reading once is not enough: wait until the
     * file has the expected size and bytes, and give up only when it stops changing for [Patience.quietMillis] or after [Patience.timeoutMillis].
     */
    fun awaitTarget(address: String, expected: Digest): Pair<Boolean, String> {
        val start = now()
        // What the app sees of the file: the size the provider says, and the size and checksum of the bytes read. The wait ends when none of it has
        // changed for [Patience.quietMillis]; so a provider that gives no size (the checksum alone tells) still ends the wait soon after the file stops
        // changing, instead of waiting for the full timeout.
        var lastSeen: Triple<Long?, Long?, String?>? = null
        var lastChange = start
        while (true) {
            val t = now()
            val size = io.meta(address)?.sizeBytes
            var digest: Digest? = null
            if (size == null || size == expected.sizeBytes) {
                digest = try {
                    digestOf(address)
                } catch (e: Exception) {
                    return false to "read-back failed (${e.javaClass.simpleName})"
                }
                if (digest == expected) return true to ""
            }
            val seen = Triple(size, digest?.sizeBytes, digest?.sha256)
            if (seen != lastSeen) {
                lastSeen = seen
                lastChange = t
            }
            if (t - lastChange > patience.quietMillis) return false to "read-back differs (size ${digest?.sizeBytes ?: size}, expected ${expected.sizeBytes})"
            if (t - start > patience.timeoutMillis) return false to "read-back timed out"
            pause(patience.pollMillis)
        }
    }

    /**
     * The changed-elsewhere check of step 6: size and modified time against the record taken at open, and when a part is missing, the checksum taken
     * at open against one taken now. Nothing is written. With no checksum and nothing to compare, the answer is "can't tell".
     */
    fun changedElsewhere(address: String, open: OpenRecord): Elsewhere {
        val meta = io.meta(address) ?: return Elsewhere.CantTell
        val size = meta.sizeBytes
        val time = meta.modifiedMillis
        if (open.sizeBytes != null && size != null && open.sizeBytes != size) return Elsewhere.Changed
        if (open.modifiedMillis != null && time != null && open.modifiedMillis != time) return Elsewhere.Changed
        if (open.sizeBytes != null && size != null && open.modifiedMillis != null && time != null) return Elsewhere.Unchanged
        val before = open.sha256 ?: return Elsewhere.CantTell
        val current = try {
            digestOf(address).sha256
        } catch (_: Exception) {
            return Elsewhere.CantTell
        }
        return if (current == before) Elsewhere.Unchanged else Elsewhere.Changed
    }

    /** True if the file's first [length] bytes equal the first [length] bytes of [candidate]: a partly written copy of that version. */
    fun isPartCopyOf(address: String, candidate: File, length: Long): Boolean = try {
        candidate.exists() && io.openRead(address).use { Hashing.isPrefixOf(it, candidate, length) }
    } catch (_: Exception) {
        false
    }
}
