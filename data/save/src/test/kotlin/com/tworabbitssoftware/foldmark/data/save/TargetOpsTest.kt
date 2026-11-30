// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.DocumentOpener
import com.tworabbitssoftware.foldmark.data.files.FileRegistry
import com.tworabbitssoftware.foldmark.data.files.NoAccessException
import com.tworabbitssoftware.foldmark.data.files.OpenOutcome
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.testing.fakeprovider.MemoryTargetIo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

/** The file-writing layer on its own (round 3: MAJ-1, MAJ-2, MIN-3, MIN-6). */
class TargetOpsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val address = "mem://provider/document/Cacak.pdf"
    private val original = ByteArray(5_000) { (it % 251).toByte() }

    private fun ops(io: MemoryTargetIo, patience: Patience = Patience(quietMillis = 300, timeoutMillis = 5_000, pollMillis = 20), clock: (() -> Long)? = null, pause: ((Long) -> Unit)? = null) =
        TargetOps(io, SaveObserver.None, patience, pause ?: { Thread.sleep(it) }, clock ?: System::currentTimeMillis)

    /** MAJ-2: a source that cannot be read is found out BEFORE the target is opened; opening it in "wt" would empty it. */
    @Test fun aSourceThatCannotBeReadIsFoundOutBeforeTheTargetIsOpened() {
        val io = MemoryTargetIo()
        val doc = io.add(address, original)
        val gone = File(tmp.root, "backup-that-is-gone.bin")
        val result = ops(io).writeVerified(address, gone, Digest("0".repeat(64), 10), "restore-copy")
        assertNull(result.mode)
        assertTrue(result.sourceGone)
        assertEquals("the file was not opened for writing", 0, doc.writeSessions)
        assertArrayEquals("and not emptied", original, doc.bytes)
    }

    /**
     * MIN-D: the file WAS opened for writing (and emptied), the write failed, and then the source was gone: the result says the file was touched AND the
     * source is gone, so the caller knows a put-back is needed (a refused open or an unreadable source before any open says not touched).
     */
    @Test fun aSourceThatVanishesAfterTheWriteStartedIsReportedAsTouched() {
        val io = MemoryTargetIo()
        val doc = io.add(address, original)
        val real = File(tmp.root, "source.bin").also { it.writeBytes(ByteArray(2_000) { 7 }) }
        var looks = 0
        val flaky = object : File(real.path) {
            override fun isFile(): Boolean = looks++ == 0 // there at the first look, gone at the second
        }
        val failingOnce = object : SaveObserver {
            var failed = false
            override fun progress(stage: String, done: Long, total: Long) {
                if (!failed) {
                    failed = true
                    throw IOException("write failed")
                }
            }
        }
        val ops = TargetOps(io, failingOnce, Patience(quietMillis = 100, timeoutMillis = 2_000, pollMillis = 10))
        val result = ops.writeVerified(address, flaky, Digest("0".repeat(64), 2_000), "save-copy")
        assertNull(result.mode)
        assertTrue("the file was opened for writing", result.touched)
        assertTrue("and then the source was gone", result.sourceGone)
        assertFalse("the file is no longer the original: it was opened and emptied, then partly written", doc.bytes.contentEquals(original))
    }

    /** MAJ-1: the cut is made on the descriptor just written. A provider that empties the file when "w" opens it must see ONE open. */
    @Test fun theCutIsMadeOnTheSameDescriptorAndTheFileIsOpenedOnce() {
        val io = MemoryTargetIo()
        val doc = io.addPreset(address, "refuse-wt-w-cuts", original)
        val smaller = ByteArray(3_000) { (it % 13).toByte() }
        val source = File(tmp.root, "smaller.bin").also { it.writeBytes(smaller) }
        val expected = com.tworabbitssoftware.foldmark.data.files.Hashing.of(smaller.inputStream())
        val result = ops(io).writeVerified(address, source, expected, "save-copy")
        assertEquals("w", result.mode)
        assertEquals(1, doc.writeSessions)
        assertArrayEquals(smaller, doc.bytes)
    }

    /** MIN-3: a provider that gives no size and no time: the wait ends soon after the file stops changing, not after the full timeout. */
    @Test fun aFailedReadBackWithoutASizeEndsAfterTheQuietTimeNotTheTimeout() {
        val io = MemoryTargetIo()
        io.addPreset(address, "no-size-no-mtime", original)
        var t = 0L
        val patience = Patience(quietMillis = 500, timeoutMillis = 120_000, pollMillis = 100)
        val (ok, note) = ops(io, patience, clock = { t }, pause = { t += it }).awaitTarget(address, Digest("f".repeat(64), 5_000))
        assertFalse(ok)
        assertTrue(note, note.startsWith("read-back differs"))
        assertTrue("ended after ${t} ms, long before the 120 s timeout", t < 5_000)
    }

    /** MIN-3: while the file keeps changing the wait goes on (a slow provider); only when it has stopped does it end. */
    @Test fun aFileThatKeepsChangingIsWaitedFor() {
        val io = MemoryTargetIo()
        val doc = io.addPreset(address, "no-size-no-mtime", ByteArray(10))
        var t = 0L
        val patience = Patience(quietMillis = 500, timeoutMillis = 120_000, pollMillis = 100)
        val expected = Digest("f".repeat(64), 5_000)
        val (ok, _) = ops(io, patience, clock = { t }, pause = {
            t += it
            if (t < 3_000) doc.bytes = ByteArray(10) { i -> (t / 100 + i).toByte() } // still changing
        }).awaitTarget(address, expected)
        assertFalse(ok)
        assertTrue("it waited while the file changed: $t", t >= 3_000)
        assertTrue(t < 5_000)
    }

    // ---------------------------------------------------------------- MIN-6: a lost grant is "no access", not "unknown"

    private class LostGrantIo : TargetIo {
        override fun meta(address: String) = null
        override fun openRead(address: String): InputStream = throw NoAccessException("access to the file was refused")
        override fun openWrite(address: String, mode: String) = throw IOException("no")
    }

    @Test fun aLostGrantOnOpenIsNoAccessNotUnknown() {
        val root = tmp.newFolder()
        val opener = DocumentOpener(LostGrantIo(), FileRegistry(root), root)
        val outcome = opener.open("content://com.example.docs/document/image%3A1234")
        assertTrue(outcome is OpenOutcome.Failed)
        assertEquals(CannotOpenReason.NoAccess, (outcome as OpenOutcome.Failed).reason)
    }
}
