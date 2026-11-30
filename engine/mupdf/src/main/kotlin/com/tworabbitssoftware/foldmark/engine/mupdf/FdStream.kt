// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.artifex.mupdf.fitz.SeekableInputStream
import java.io.FileDescriptor
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Lets MuPDF read a PDF straight from a file descriptor, so the engine never needs a path or a `content://` address.
 *
 * MuPDF asks for a few kilobytes at a time and jumps around the file (the cross-reference table is at the end). Every request
 * is a call from native code into Java, so reading one 64 KB block and serving the small requests from it is much cheaper than a
 * system call per request (the first version, without it, took about 30 ms to load page 1 of a 100 MB file).
 */
internal class FdStream(descriptor: FileDescriptor) : SeekableInputStream {
    private val input = FileInputStream(descriptor)
    private val channel: FileChannel = input.channel
    private val size: Long = channel.size()
    private var position = 0L
    private val block = ByteArray(BLOCK)
    private var blockStart = -1L
    private var blockLength = 0

    override fun read(buffer: ByteArray): Int {
        var copied = 0
        while (copied < buffer.size && position < size) {
            if (position < blockStart || position >= blockStart + blockLength) {
                if (!fill(position)) break
            }
            val n = minOf(buffer.size - copied, (blockStart + blockLength - position).toInt())
            System.arraycopy(block, (position - blockStart).toInt(), buffer, copied, n)
            position += n
            copied += n
        }
        return if (copied == 0 && buffer.isNotEmpty()) -1 else copied
    }

    /** Reads the aligned block that holds [at]. False when nothing could be read (end of file). */
    private fun fill(at: Long): Boolean {
        val start = at - at % BLOCK
        val read = channel.read(ByteBuffer.wrap(block), start)
        if (read <= 0) return false
        blockStart = start
        blockLength = read
        return at < start + read
    }

    override fun seek(offset: Long, whence: Int): Long {
        val target = when (whence) {
            SeekableInputStream.SEEK_SET -> offset
            SeekableInputStream.SEEK_CUR -> position + offset
            else -> size + offset
        }
        position = target.coerceAtLeast(0L)
        return position
    }

    override fun position(): Long = position

    private companion object {
        const val BLOCK = 64 * 1024
    }
}
