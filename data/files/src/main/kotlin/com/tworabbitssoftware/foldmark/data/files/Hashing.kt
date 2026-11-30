// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** A checksum and a size: how the app tells two versions of a file apart. [sha256] is lower-case hexadecimal. */
data class Digest(val sha256: String, val sizeBytes: Long)

/** Checksums and copies that read a file once. Nothing here uses `InputStream.readNBytes(byte[], int, int)`: it does not exist on Android 10. */
object Hashing {
    private const val BLOCK = 64 * 1024

    fun of(file: File): Digest = file.inputStream().use { of(it) }

    /** Reads [input] to its end. */
    fun of(input: InputStream): Digest = copyAndHash(input, null)

    /**
     * Copies [input] to [output] (if given) and hashes what was read, in one pass. [onProgress] gets the bytes done so far.
     * The caller closes both streams.
     */
    @Throws(IOException::class)
    fun copyAndHash(input: InputStream, output: OutputStream?, onProgress: ((Long) -> Unit)? = null): Digest {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BLOCK)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            md.update(buffer, 0, read)
            output?.write(buffer, 0, read)
            total += read
            onProgress?.invoke(total)
        }
        return Digest(hex(md.digest()), total)
    }

    /** Reads up to [want] bytes into [buffer]; fewer only at the end of the stream. A loop, because one `read` may return less. */
    @Throws(IOException::class)
    fun readFully(input: InputStream, buffer: ByteArray, want: Int): Int {
        var done = 0
        while (done < want) {
            val read = input.read(buffer, done, want - done)
            if (read < 0) break
            done += read
        }
        return done
    }

    /** True when the first [length] bytes of [stream] equal the first [length] bytes of [file] (and [file] has at least [length] bytes). */
    @Throws(IOException::class)
    fun isPrefixOf(stream: InputStream, file: File, length: Long): Boolean {
        if (length > file.length()) return false
        val a = ByteArray(BLOCK)
        val b = ByteArray(BLOCK)
        var done = 0L
        file.inputStream().use { fileIn ->
            while (done < length) {
                val want = minOf(BLOCK.toLong(), length - done).toInt()
                val ra = readFully(stream, a, want)
                val rb = readFully(fileIn, b, want)
                if (ra != rb) return false
                for (i in 0 until ra) if (a[i] != b[i]) return false
                if (ra == 0) break
                done += ra
            }
        }
        return done == length
    }

    private fun hex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0f]
        }
        return String(chars)
    }
}
