// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * `WriteResult.incremental` means "the new file starts with the old file's bytes", and the save's prefix rule relies on that meaning and on nothing
 * else. The check is a pure function over the new file and a reader of the old one.
 */
class PrefixRuleTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray) = File(folder.root, name).also { it.writeBytes(bytes) }

    private fun check(newFile: File, old: File): Triple<Long, String, Boolean> =
        RandomAccessFile(old, "r").use { raf ->
            NewVersionWriter.checksumAndPrefix(newFile, old.length()) { buffer, offset, length, position ->
                raf.seek(position)
                raf.read(buffer, offset, length)
            }
        }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    @Test fun `a file that is the old bytes plus more starts with them`() {
        val old = bytes(1_000_000, 1)
        val new = old + bytes(5_000, 9)
        val (size, sha, prefix) = check(file("new", new), file("old", old))
        assertTrue(prefix)
        assertEquals(new.size.toLong(), size)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(new).joinToString("") { "%02x".format(it) }, sha)
    }

    @Test fun `a file with one changed byte inside the old part does not`() {
        val old = bytes(600_000, 1)
        val changed = (old + bytes(100, 2)).also { it[400_000] = (it[400_000] + 1).toByte() }
        assertFalse("a full rewrite that happens to keep the length is not an append", check(file("new", changed), file("old", old)).third)
    }

    @Test fun `a changed byte in the very first or the last old byte is found`() {
        val old = bytes(300_000, 1)
        val first = (old + bytes(10, 2)).also { it[0] = (it[0] + 1).toByte() }
        val last = (old + bytes(10, 2)).also { it[old.size - 1] = (it[old.size - 1] + 1).toByte() }
        assertFalse(check(file("first", first), file("old", old)).third)
        assertFalse(check(file("last", last), file("old", old)).third)
    }

    @Test fun `a file shorter than the old one does not`() {
        val old = bytes(10_000, 1)
        assertFalse(check(file("new", old.copyOf(9_999)), file("old", old)).third)
        assertFalse("an empty file", check(file("empty", ByteArray(0)), file("old", old)).third)
    }

    @Test fun `a file exactly equal to the old one starts with it`() {
        val old = bytes(10_000, 1)
        assertTrue(check(file("new", old), file("old", old)).third)
    }

    @Test fun `a new file bigger than the read buffer is compared across the buffer boundary`() {
        val old = bytes(700_000, 3) // more than two 256 KB reads
        val new = (old + bytes(10, 4)).also { it[262_144] = (it[262_144] + 1).toByte() } // the first byte of the second read
        assertFalse(check(file("new", new), file("old", old)).third)
    }

    @Test fun `an old file that cannot be read to its end is not a prefix`() {
        val old = bytes(10_000, 1)
        val result = NewVersionWriter.checksumAndPrefix(file("new", old), old.size.toLong()) { _, _, _, _ -> -1 }
        assertFalse(result.third)
    }
}
