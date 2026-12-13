// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.Quad
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The real edit ledger on a real folder: what is written survives a new object over the same files, and a kill cannot leave a mix. */
class FileEditLedgerTest {
    @get:Rule val folder = TemporaryFolder()

    private val id = DocumentId("Čačak")
    private val record = OpenRecord(sizeBytes = 2_600, modifiedMillis = 1_700_000_000_000, sha256 = "ab12")
    private val quad = Quad(1.5f, 2.25f, 30.125f, 2.25f, 1.5f, 14.75f, 30.125f, 14.75f)
    private fun highlight(page: Int = 0, colour: Int = 0xFFFFFF00.toInt()) = EditOp.AddHighlight(page, listOf(quad), colour)

    private fun ledger(dir: File = File(folder.root, "doc")) = FileEditLedger(id, dir, clock = { 1_000L })

    // ---------------------------------------------------------------- the journal

    @Test fun `an edit is on disk before append returns and a new ledger over the same folder reads it exactly`() = runBlocking {
        val first = ledger()
        val entry = first.append(highlight(page = 3))
        assertEquals(1L, entry.seq)
        assertEquals(1_000L, entry.timeMillis)
        // a new object over the same files: what a restart sees
        val second = ledger()
        val read = second.entriesAfterBase().single()
        assertEquals(entry, read)
        assertEquals(listOf(quad), (read.op as EditOp.AddHighlight).quads)
        assertEquals(1, second.unsavedCount.value)
        assertEquals(1L, second.lastSeq.value)
    }

    @Test fun `seq numbers rise by one from one and the entries come back in order`() = runBlocking {
        val l = ledger()
        repeat(4) { l.append(highlight(page = it)) }
        assertEquals(listOf(1L, 2L, 3L, 4L), ledger().entriesAfterBase().map { it.seq })
        assertEquals(listOf(3L, 4L), ledger().entriesAfter(2).map { it.seq })
    }

    @Test fun `a line cut short by a kill is dropped, and the next edit is not glued to it`() = runBlocking {
        val l = ledger()
        l.append(highlight(page = 0))
        l.append(highlight(page = 1))
        val journal = File(folder.root, "doc/journal")
        journal.appendText("3\t1000\tH\t2\t-256\t1.5,2.") // the kill came in the middle of the third line
        val reread = ledger()
        assertEquals(listOf(1L, 2L), reread.entriesAfterBase().map { it.seq })
        val next = reread.append(highlight(page = 2))
        assertEquals(3L, next.seq)
        assertEquals(listOf(1L, 2L, 3L), ledger().entriesAfterBase().map { it.seq })
    }

    @Test fun `a line with a wrong checksum is not believed`() = runBlocking {
        ledger().append(highlight())
        val journal = File(folder.root, "doc/journal")
        journal.writeText(journal.readText().replace("\tH\t0\t", "\tH\t9\t")) // changed after it was written
        assertTrue(ledger().entriesAfterBase().isEmpty())
    }

    @Test fun `quads with awkward numbers come back bit for bit`() = runBlocking {
        val odd = Quad(-0.0001f, 1e-7f, 123456.79f, Float.MIN_VALUE, 3.4e38f, -3.4e38f, 0.1f, 1f / 3f)
        val l = ledger()
        l.append(EditOp.AddHighlight(0, listOf(odd, quad), 0x11223344))
        val read = ledger().entriesAfterBase().single().op as EditOp.AddHighlight
        assertEquals(listOf(odd, quad), read.quads)
        assertEquals(0x11223344, read.colorArgb)
    }

    @Test fun `a highlight with no quads is kept`() = runBlocking {
        ledger().append(EditOp.AddHighlight(5, emptyList(), 1))
        assertEquals(EditOp.AddHighlight(5, emptyList(), 1), ledger().entriesAfterBase().single().op)
    }

    // ---------------------------------------------------------------- the marks

    @Test fun `the marks start at zero and nothing is pending`() = runBlocking {
        val l = ledger()
        assertEquals(0L, l.baseUpToSeq.value)
        assertEquals(0L, l.savedUpToSeq.value)
        assertNull(l.savedNotSwappedUpTo())
        assertNull(l.openRecord())
        assertNull(l.workingCopy)
    }

    @Test fun `markSavedNotSwapped keeps the mark and the record together, and takes them out of the count at once`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(3, record)
        assertEquals("from Match on they are not counted as unsaved", 0, l.unsavedCount.value)
        val again = ledger()
        assertEquals(3L, again.savedNotSwappedUpTo())
        assertEquals(record, again.openRecord())
        assertEquals(0, again.unsavedCount.value)
        assertEquals(0L, again.savedUpToSeq.value)
    }

    @Test fun `commitSwap writes the address, the base mark and the saved mark in one step`() = runBlocking {
        val l = ledger()
        repeat(4) { l.append(highlight()) }
        l.markSavedNotSwapped(3, record)
        val address = File("working-copies/Šabac Žabalj.pdf")
        l.commitSwap(address, 3, promoteSaved = true)
        val again = ledger()
        assertEquals(address, again.workingCopy)
        assertEquals(3L, again.baseUpToSeq.value)
        assertEquals(3L, again.savedUpToSeq.value)
        assertNull("the pending mark became the saved mark", again.savedNotSwappedUpTo())
        assertEquals("only the entry made after the save is unsaved", 1, again.unsavedCount.value)
        assertEquals("a reload replays only what is after the base", listOf(4L), again.entriesAfterBase().map { it.seq })
        assertEquals("the record of the save stays", record, again.openRecord())
    }

    @Test fun `commitSwap without promotion moves the base only`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        l.commitSwap(File("copy.pdf"), 2, promoteSaved = false)
        val again = ledger()
        assertEquals(2L, again.baseUpToSeq.value)
        assertEquals(0L, again.savedUpToSeq.value)
        assertEquals("nothing counts as saved", 2, again.unsavedCount.value)
        assertTrue(again.entriesAfterBase().isEmpty())
    }

    @Test fun `entries that are in the base and in the user's file are tidied away from the disk`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.commitSwap(File("copy.pdf"), 3, promoteSaved = true)
        assertEquals("", File(folder.root, "doc/journal").readText())
        l.append(highlight())
        assertEquals("the numbers go on", 4L, ledger().entriesAfterBase().single().seq)
    }

    @Test fun `a commitSwap that cannot write leaves the old state, in memory and on disk`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        l.markSavedNotSwapped(2, record)
        File(folder.root, "doc/state.tmp").mkdirs() // the temporary file cannot be made: a folder is in its place
        assertThrows(IOException::class.java) { runBlocking { l.commitSwap(File("copy.pdf"), 2, promoteSaved = true) } }
        assertEquals(0L, l.baseUpToSeq.value)
        assertEquals(0L, l.savedUpToSeq.value)
        assertEquals(2L, l.savedNotSwappedUpTo())
        File(folder.root, "doc/state.tmp").deleteRecursively()
        val again = ledger()
        assertEquals(0L, again.baseUpToSeq.value)
        assertNull(again.workingCopy)
        assertEquals(2L, again.savedNotSwappedUpTo())
    }

    @Test fun `a temporary file left by a kill before the rename changes nothing`() = runBlocking {
        val l = ledger()
        l.append(highlight())
        l.commitSwap(File("copy.pdf"), 1, promoteSaved = false)
        File(folder.root, "doc/state.tmp").writeText("foldmark-ledger 1\nbase 99\nsaved 99\n")
        val again = ledger()
        assertEquals(1L, again.baseUpToSeq.value)
        assertEquals(0L, again.savedUpToSeq.value)
    }

    // ---------------------------------------------------------------- discard

    @Test fun `discardUnsaved drops the entries after the later mark and moves no mark`() = runBlocking {
        val l = ledger()
        repeat(5) { l.append(highlight()) }
        l.commitSwap(File("copy.pdf"), 2, promoteSaved = false) // base 2, saved 0
        l.discardUnsaved()
        assertEquals("the base is the later mark", listOf<Long>(), ledger().entriesAfter(2).map { it.seq })
        assertEquals(2L, l.baseUpToSeq.value)
        assertEquals(0L, l.savedUpToSeq.value)
        assertEquals("the highest number ever given stays, though 3 to 5 are gone", 5L, l.lastSeq.value)
        assertEquals("the next edit takes the next number, never one thrown away", 6L, l.append(highlight()).seq)
    }

    // K31: the number the Discard changes row follows is what a Discard would drop, not what is unsaved

    @Test fun `with no save pending a Discard would drop exactly the unsaved entries`() = runBlocking {
        val l = ledger()
        assertEquals(0, l.discardableCount.value)
        repeat(3) { l.append(highlight()) }
        assertEquals(3, l.unsavedCount.value)
        assertEquals(3, l.discardableCount.value)
        l.markSavedNotSwapped(2, record)
        l.commitSwap(File("copy.pdf"), 2, promoteSaved = true) // 1 and 2 are saved
        assertEquals(1, l.unsavedCount.value)
        assertEquals(1, l.discardableCount.value)
    }

    @Test fun `after Later the entries inside the kept new version are unsaved but not discardable, and only a later edit is`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        l.commitSwap(File("kept-new-version.pdf"), 2, promoteSaved = false) // Later: base 2, nothing saved in the user's file
        assertEquals("both are still counted as unsaved (the status line and D-02 say so)", 2, l.unsavedCount.value)
        assertEquals("but a Discard would drop none of them", 0, l.discardableCount.value)
        l.append(highlight())
        assertEquals(3, l.unsavedCount.value)
        assertEquals(1, l.discardableCount.value)
        assertEquals("the same after the ledger is read again from the disk", 1, ledger().discardableCount.value)
        l.discardUnsaved()
        assertEquals("only the edit made after Later went", 0, l.discardableCount.value)
        assertEquals("the two inside the kept new version stay unsaved", 2, l.unsavedCount.value)
        assertEquals(0, ledger().discardableCount.value)
    }

    @Test fun `a save written but not swapped leaves nothing to discard`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(3, record)
        assertEquals(0, l.unsavedCount.value)
        assertEquals(0, l.discardableCount.value)
    }

    @Test fun `discardUnsaved after a save drops what came after the saved mark`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(2, record)
        l.commitSwap(File("copy.pdf"), 2, promoteSaved = true)
        l.discardUnsaved()
        assertEquals(0, l.unsavedCount.value)
        assertTrue(ledger().entriesAfterBase().isEmpty())
    }

    @Test fun `discardUnsaved keeps the entries of a save that was written but not swapped`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(3, record) // in the user's file, the swap failed: base 0, saved 0, pending 3
        l.discardUnsaved()
        assertEquals("they are not offered back as unsaved, and not thrown away either", listOf(1L, 2L, 3L), ledger().entriesAfterBase().map { it.seq })
        assertEquals(3L, ledger().savedNotSwappedUpTo())
    }

    @Test fun `discardUpTo drops the entries of the save, resets the marks and writes the restored record in one step`() = runBlocking {
        val l = ledger()
        repeat(4) { l.append(highlight()) }
        l.markSavedNotSwapped(3, record)
        l.commitSwap(File("kept-new-version.pdf"), 3, promoteSaved = false) // after Later: base 3, nothing saved
        val restored = OpenRecord(sizeBytes = 2_100, modifiedMillis = 1_600_000_000_000, sha256 = "cd34")
        l.discardUpTo(3, restored)
        val again = ledger()
        assertEquals(restored, again.openRecord())
        assertEquals(0L, again.baseUpToSeq.value)
        assertEquals(0L, again.savedUpToSeq.value)
        assertNull(again.savedNotSwappedUpTo())
        assertEquals("the entry made after the save keeps its number", listOf(4L), again.entriesAfterBase().map { it.seq })
        assertEquals(1, again.unsavedCount.value)
        assertEquals(restored, l.openRecord())
    }

    @Test fun `discardUpTo that cannot write changes nothing`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        l.markSavedNotSwapped(2, record)
        File(folder.root, "doc/state.tmp").mkdirs()
        assertThrows(IOException::class.java) { runBlocking { l.discardUpTo(2, OpenRecord(1, 2, "x")) } }
        assertEquals(record, l.openRecord())
        assertEquals(2L, l.savedNotSwappedUpTo())
        assertEquals(listOf(1L, 2L), l.entriesAfterBase().map { it.seq })
    }

    @Test fun `after discardUpTo with nothing left the next edit still gets a fresh number`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.discardUpTo(3, record)
        val restarted = ledger()
        assertEquals(3L, restarted.lastSeq.value)
        assertEquals(4L, restarted.append(highlight()).seq)
        assertEquals(listOf(4L), ledger().entriesAfterBase().map { it.seq })
    }

    // ---------------------------------------------------------------- a failed journal write (WO-3 round 2)

    /** A journal whose append writes only the first [partial] bytes and then fails (the disk is full), for as many calls as [failures] says. */
    private class FailingJournal(var failures: Int, private val partial: Int = 7, var truncateWorks: Boolean = true) : JournalFileIo {
        override fun append(file: File, bytes: ByteArray) {
            if (failures > 0) {
                failures--
                file.appendBytes(bytes.copyOf(partial)) // a fragment is left on disk
                throw IOException("No space left on device")
            }
            JournalFileIo.Default.append(file, bytes)
        }

        override fun truncate(file: File, length: Long) {
            if (!truncateWorks) throw IOException("cannot truncate")
            JournalFileIo.Default.truncate(file, length)
        }

        override fun replace(file: File, bytes: ByteArray) = JournalFileIo.Default.replace(file, bytes)
    }

    private fun ledgerOver(io: JournalFileIo) = FileEditLedger(id, File(folder.root, "doc"), clock = { 1_000L }, journalIo = io)

    @Test fun `after a failed append a good append is on disk whole and a new ledger reads it`() = runBlocking {
        val io = FailingJournal(failures = 0)
        val l = ledgerOver(io)
        l.append(highlight(page = 0)) // seq 1
        io.failures = 1
        assertThrows(IOException::class.java) { runBlocking { l.append(highlight(page = 1)) } } // a fragment was written, then cut back
        assertEquals("the failed edit took no number", 1L, l.lastSeq.value)
        val good = l.append(highlight(page = 2))
        assertEquals(2L, good.seq)
        val fresh = ledger()
        assertEquals("the good edit is there, and the fragment is gone", listOf(1L, 2L), fresh.entriesAfterBase().map { it.seq })
        assertEquals(2, (fresh.entriesAfterBase().last().op as EditOp.AddHighlight).page)
        assertEquals("no fragment and no repeated line on disk", 2, File(folder.root, "doc/journal").readText().lines().count { it.isNotEmpty() })
    }

    @Test fun `when the write succeeded but could not be forced to disk the number is not on disk twice`() = runBlocking {
        val l = ledgerOver(object : JournalFileIo {
            var first = true
            override fun append(file: File, bytes: ByteArray) {
                file.appendBytes(bytes) // the whole line is written...
                if (first) {
                    first = false
                    throw IOException("sync failed") // ...but the sync fails
                }
            }

            override fun truncate(file: File, length: Long) = JournalFileIo.Default.truncate(file, length)

            override fun replace(file: File, bytes: ByteArray) = JournalFileIo.Default.replace(file, bytes)
        })
        assertThrows(IOException::class.java) { runBlocking { l.append(highlight(page = 5)) } }
        val good = l.append(highlight(page = 6))
        assertEquals("the edit the user was told failed is not on disk", listOf(good.seq), ledger().entriesAfterBase().map { it.seq })
        assertEquals(6, (ledger().entriesAfterBase().single().op as EditOp.AddHighlight).page)
    }

    @Test fun `when the cut fails too appends are refused until the journal is rewritten from memory`() = runBlocking {
        val io = FailingJournal(failures = 0)
        val l = ledgerOver(io)
        l.append(highlight(page = 0))
        io.failures = 1
        io.truncateWorks = false
        assertThrows(IOException::class.java) { runBlocking { l.append(highlight(page = 1)) } } // fragment stays on disk
        io.truncateWorks = true
        val good = l.append(highlight(page = 2)) // the next append first rewrites the journal from memory, then adds its line
        assertEquals(2L, good.seq)
        assertEquals(listOf(1L, 2L), ledger().entriesAfterBase().map { it.seq })
    }

    @Test fun `the state with the newest seq is on disk before the journal is replaced, so a kill between the two never reuses a seq`() = runBlocking {
        var stateWhenTheJournalWasReplaced: String? = null
        val io = object : JournalFileIo {
            var appendLeavesAFragment = false
            var killTheRename = false

            override fun append(file: File, bytes: ByteArray) {
                if (appendLeavesAFragment) {
                    file.appendBytes(bytes.copyOf(5))
                    throw IOException("No space left on device")
                }
                JournalFileIo.Default.append(file, bytes)
            }

            override fun truncate(file: File, length: Long) = throw IOException("cannot truncate")

            override fun replace(file: File, bytes: ByteArray) {
                if (killTheRename) {
                    stateWhenTheJournalWasReplaced = File(folder.root, "doc/state").takeIf { it.isFile }?.readText()
                    throw IOException("killed before the rename") // the journal on disk stays as it was
                }
                JournalFileIo.Default.replace(file, bytes)
            }
        }
        val l = ledgerOver(io)
        repeat(3) { l.append(highlight()) } // seqs 1 to 3: only the journal knows them, the state file was never written
        assertEquals("no state file yet", null, File(folder.root, "doc/state").takeIf { it.isFile })
        io.appendLeavesAFragment = true
        assertThrows(IOException::class.java) { runBlocking { l.append(highlight()) } } // a fragment stays and the cut fails: the next append rewrites the journal
        io.appendLeavesAFragment = false
        io.killTheRename = true
        assertThrows(IOException::class.java) { runBlocking { l.append(highlight()) } } // the rewrite writes the state first, then the rename is "killed"
        val state = stateWhenTheJournalWasReplaced
        assertTrue("the state was on disk, with seq 3, when the journal was about to be replaced: $state", state != null && state.lines().contains("last 3"))
        val afterTheKill = ledger()
        assertEquals("every seq ever given is known", 3L, afterTheKill.lastSeq.value)
        assertEquals("and the next edit takes a new one", 4L, afterTheKill.append(highlight()).seq)
    }

    // ---------------------------------------------------------------- which file the document is opened from

    @Test fun `a missing working copy with marks or entries is not replaced by the picked file silently`() = runBlocking {
        val copy = File(folder.root, "copy.pdf").also { it.writeText("a copy") }
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        l.commitSwap(copy, 1, promoteSaved = false) // base 1: the journal's marks refer to the copy
        assertEquals("the copy is there: it is the base", OpenBase.WorkingCopy(copy), ledger().openBase())
        copy.delete()
        assertEquals("the copy is gone: read-only on the picked file, not replayed", OpenBase.PickedFileReadOnly, ledger().openBase())
        assertEquals("the journal is unchanged", listOf(2L), ledger().entriesAfterBase().map { it.seq })
        assertEquals(1L, ledger().baseUpToSeq.value)
    }

    @Test fun `a missing working copy under entries only is also read-only, and without a copy or without anything depending on it nothing changes`() = runBlocking {
        val none = ledger()
        assertEquals("no copy was ever made: the picked file", OpenBase.PickedFile, none.openBase())
        none.append(highlight())
        assertEquals("entries but no copy was ever made: the picked file, replayed", OpenBase.PickedFile, none.openBase())
        val copy = File(folder.root, "copy.pdf") // never created
        none.commitSwap(copy, 0, promoteSaved = false)
        assertEquals("an address, a missing copy and an entry", OpenBase.PickedFileReadOnly, ledger().openBase())
        ledger().discardUnsaved()
        assertEquals("nothing depends on the copy any more: the picked file as before", OpenBase.PickedFile, ledger().openBase())
    }

    @Test fun `with no address but a mark the picked file is opened read-only and the journal is left alone`() = runBlocking {
        val record = OpenRecord(sizeBytes = 10, modifiedMillis = 5, sha256 = "ab")
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        assertEquals("entries alone, before any save: the picked file, replayed", OpenBase.PickedFile, ledger().openBase())
        l.markSavedNotSwapped(2, record) // a save reached Match; the process died before the first swap recorded a working copy
        assertEquals("a pending mark and no address: read-only, not replayed", OpenBase.PickedFileReadOnly, ledger().openBase())
        assertEquals("the journal is unchanged", listOf(1L, 2L), ledger().entriesAfter(0).map { it.seq })
        assertEquals(2L, ledger().savedNotSwappedUpTo())
    }

    @Test fun `with no address but a saved or a base mark the picked file is also opened read-only`() = runBlocking {
        val record = OpenRecord(sizeBytes = 10, modifiedMillis = 5, sha256 = "ab")
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(2, record)
        l.commitSwap(File(folder.root, "copy.pdf"), 2, promoteSaved = true) // saved 2, base 2, an address
        File(folder.root, "doc/state").writeText(File(folder.root, "doc/state").readLines().filterNot { it.startsWith("address") }.joinToString("\n") + "\naddress -\n")
        assertEquals("a saved mark and a base mark, no address", OpenBase.PickedFileReadOnly, ledger().openBase())
    }

    @Test fun `a state file that cannot be read is not overwritten by the repair of a damaged journal`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        val state = File(folder.root, "doc/state")
        val future = "foldmark-ledger 9\nbase 7\nsaved 6\nlast 12\nsomething this version does not know\n"
        state.writeText(future) // written by a newer version of the app
        File(folder.root, "doc/journal").appendText("7\t1000\tH\t0") // a line cut short by a kill: the load repairs the journal
        val reopened = ledger()
        assertEquals("the state file is untouched", future, state.readText())
        assertEquals("the whole lines of the journal are still read", listOf(1L, 2L), reopened.entriesAfter(0).map { it.seq })
        assertTrue("and the journal itself was repaired", File(folder.root, "doc/journal").readText().lines().filter { it.isNotEmpty() }.size == 2)
    }

    /** Cycle 33 (the reviewer's MIN-1, the architect's MIN-1): an untrusted state file is not a state: read-only unreplayed, nothing written over it, a Discard changes nothing. */
    @Test fun `an unreadable state with journal entries and a saved file opens read-only and nothing writes over it`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.markSavedNotSwapped(2, record)
        l.commitSwap(File(folder.root, "copy.pdf"), 2, promoteSaved = true) // saved 2, base 2, an address
        val state = File(folder.root, "doc/state")
        for (damaged in listOf("foldmark-ledger 9\nbase 7\nsaved 6\nlast 12\n", "not our header at all\n", "")) {
            state.writeText(damaged)
            val reopened = ledger()
            assertEquals("a state that was not read says nothing: read-only, unreplayed (${damaged.take(16)})", OpenBase.PickedFileReadOnly, reopened.openBase())
            assertThrows(IOException::class.java) { runBlocking { reopened.markSavedNotSwapped(3, record) } }
            assertThrows(IOException::class.java) { runBlocking { reopened.commitSwap(File(folder.root, "other.pdf"), 3, promoteSaved = false) } }
            assertThrows(IOException::class.java) { runBlocking { reopened.discardUnsaved() } }
            assertThrows(IOException::class.java) { runBlocking { reopened.discardUpTo(3, record) } }
            assertEquals("the state file is untouched", damaged, state.readText())
            assertEquals("and the journal is whole (entries 1 and 2 were compacted away by the saved swap)", listOf(3L), reopened.entriesAfter(0).map { it.seq })
        }
    }

    /** Final round add-on, MIN-1 (reviewer, cycle 33): ONE line that does not parse makes the whole state untrusted, even with a readable working copy; the key must not fall back to a default. */
    @Test fun `a state line that does not parse makes the state untrusted even when the working copy is readable`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        val copy = File(folder.root, "copy.pdf").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        l.markSavedNotSwapped(2, record)
        l.commitSwap(copy, 2, promoteSaved = true)
        assertEquals("sanity: an intact state opens the readable working copy", OpenBase.WorkingCopy(copy), ledger().openBase())
        val state = File(folder.root, "doc/state")
        val intact = state.readLines()
        for ((key, damaged) in listOf("base" to "base x", "saved" to "saved", "last" to "last 1.5", "floor" to "floor -", "pending" to "pending abc", "address" to "address %zz")) {
            state.writeText(intact.joinToString("\n", postfix = "\n") { if (it.startsWith("$key ")) damaged else it })
            val text = state.readText()
            assertTrue("the readable working copy is still there", copy.isFile && copy.canRead())
            val reopened = ledger()
            assertEquals("a damaged '$key' line: read-only, unreplayed", OpenBase.PickedFileReadOnly, reopened.openBase())
            assertThrows(IOException::class.java) { runBlocking { reopened.markSavedNotSwapped(3, record) } }
            assertEquals("the state file is untouched ($key)", text, state.readText())
        }
    }

    /**
     * Cycle 34 / the architect's LOW-2: a known key that is MISSING, a key that is UNKNOWN, or a key TWICE makes the state untrusted. All seven keys are required
     * (every write has every one; none is optional), so a missing key is a lost mark and never a default.
     */
    @Test fun `a missing key an unknown key or a repeated key makes the state untrusted even when the working copy is readable`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        val copy = File(folder.root, "copy.pdf").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        l.markSavedNotSwapped(2, record)
        l.commitSwap(copy, 2, promoteSaved = true)
        val state = File(folder.root, "doc/state")
        val intact = state.readLines()
        assertEquals("the keys the writer writes are exactly the required ones", REQUIRED_STATE_KEYS, intact.drop(1).map { it.substringBefore(' ') }.toSet())
        val damaged = LinkedHashMap<String, List<String>>()
        for (key in REQUIRED_STATE_KEYS) damaged["missing $key"] = intact.filterNot { it.startsWith("$key ") }
        damaged["unknown key"] = intact + "mystery 1"
        damaged["repeated key"] = intact + "base 2"
        damaged["empty line"] = intact + ""
        for ((what, lines) in damaged) {
            state.writeText(lines.joinToString("\n", postfix = "\n"))
            val text = state.readText()
            assertTrue("the readable working copy is there ($what)", copy.isFile && copy.canRead())
            val reopened = ledger()
            assertEquals("$what: read-only, unreplayed", OpenBase.PickedFileReadOnly, reopened.openBase())
            assertThrows(IOException::class.java) { runBlocking { reopened.markSavedNotSwapped(3, record) } }
            assertEquals("the state file is untouched ($what)", text, state.readText())
        }
        state.writeText(intact.joinToString("\n", postfix = "\n"))
        assertEquals("and the intact state is trusted again", OpenBase.WorkingCopy(copy), ledger().openBase())
    }

    /** A missing state file is a fresh ledger, not an untrusted one: it is trusted and may be written. */
    @Test fun `a missing state file is trusted`() = runBlocking {
        val l = ledger()
        assertEquals(OpenBase.PickedFile, l.openBase())
        l.markSavedNotSwapped(1, record) // writes a state
        assertTrue(File(folder.root, "doc/state").isFile)
    }

    @Test fun `a state file that does not exist yet is written by the repair so the newest seq is kept`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) }
        File(folder.root, "doc/journal").appendText("7\t1000\tH\t0") // a cut line
        ledger() // the repair
        assertTrue("the state now knows the newest seq", File(folder.root, "doc/state").readLines().contains("last 2"))
    }

    @Test fun `a discard that cannot write the journal changes nothing in memory or on disk`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.commitSwap(File("copy.pdf"), 1, promoteSaved = false) // base 1: entries 2 and 3 would be dropped
        File(folder.root, "doc/state.tmp").mkdirs() // the state cannot be written: the discard fails first
        assertThrows(IOException::class.java) { runBlocking { l.discardUnsaved() } }
        assertEquals("memory is as it was", listOf(2L, 3L), l.entriesAfter(1).map { it.seq })
        File(folder.root, "doc/state.tmp").deleteRecursively()
        assertEquals("and so is the disk", listOf(2L, 3L), ledger().entriesAfter(1).map { it.seq })
    }

    // ---------------------------------------------------------------- seqs only grow

    @Test fun `a seq is never used again after a discard, also after a restart`() = runBlocking {
        val l = ledger()
        repeat(3) { l.append(highlight()) }
        l.discardUnsaved() // 1 to 3 go
        assertEquals("the highest number ever given stays", 3L, l.lastSeq.value)
        assertEquals(4L, l.append(highlight()).seq)
        l.discardUnsaved()
        val restarted = ledger()
        assertEquals(4L, restarted.lastSeq.value)
        assertEquals(5L, restarted.append(highlight()).seq)
    }

    @Test fun `the highest seq is persisted when the journal is rewritten without the lines that held it`() = runBlocking {
        val l = ledger()
        repeat(2) { l.append(highlight()) } // 1, 2 are only in the journal; the state file does not know 2 yet
        l.discardUnsaved()
        val restarted = ledger()
        assertEquals("a restart after the lines are gone still knows the numbers were given", 2L, restarted.lastSeq.value)
        assertEquals(3L, restarted.append(highlight()).seq)
    }
    /**
     * One-doc r3 NIT-1: [FileEditLedgers.forget] never forgets a ledger whose state cannot be trusted, even when nothing is unsaved and even when the user confirmed (the state is the only
     * trace of what the ledger held). The ledger and its folder stay exactly as they were, and it says false; only the recovered entry's way out (`evenIfItCannotBeRead`, after a copy was read back) lets it go.
     */
    @Test fun `forget leaves a ledger whose state cannot be trusted where it is and says false`() = runBlocking {
        val ledgers = FileEditLedgers(File(folder.root, "ledgers"))
        val ledger = ledgers.forDocument(id)
        ledger.append(highlight())
        ledger.markSavedNotSwapped(1, record) // nothing is unsaved any more: only the damaged state stops the forgetting
        val state = File(folder.root, "ledgers").walkTopDown().first { it.isFile && it.name == "state" }
        state.writeText("not our header at all\n")
        val folderOfLedger = state.parentFile
        val before = folderOfLedger.walkTopDown().filter { it.isFile }.associate { it.name to it.readText() }
        val reopened = FileEditLedgers(File(folder.root, "ledgers"))
        assertFalse("a damaged state is never trusted", reopened.fileLedger(id).isTrusted)
        assertFalse("not forgotten", reopened.forget(id))
        assertFalse("not forgotten even when the user confirmed", reopened.forget(id, confirmedByTheUser = true))
        assertTrue("the folder is still there", folderOfLedger.isDirectory)
        assertEquals("every file of it is as it was", before, folderOfLedger.walkTopDown().filter { it.isFile }.associate { it.name to it.readText() })
        assertFalse("nothing was moved into the trash", File(folder.root, "ledgers-trash").exists())
        assertSame("the ledger object is the one still known", reopened.fileLedger(id), reopened.fileLedger(id))
        // the one way out: a recovered entry whose copy was read back (the caller says so)
        assertTrue(reopened.forget(id, confirmedByTheUser = true, evenIfItCannotBeRead = true))
        assertFalse(folderOfLedger.exists())
    }

    // ---------------------------------------------------------------- the registry

    @Test fun `the same id always gives the same ledger object, and different ids different folders`() {
        val ledgers = FileEditLedgers(File(folder.root, "ledgers"))
        val a = ledgers.forDocument(DocumentId("Čačak"))
        assertSame(a, ledgers.forDocument(DocumentId("Čačak")))
        val b = ledgers.forDocument(DocumentId("Ćuprija"))
        assertFalse(a === b)
        runBlocking {
            a.append(highlight())
            assertEquals("another document's ledger is separate", 0, b.unsavedCount.value)
        }
        // an id with characters a file name cannot hold is fine
        assertNotNull(ledgers.forDocument(DocumentId("content://x/y z?q=1\\..\\")))
        // a new registry over the same root finds the journal of the first
        assertEquals(1, FileEditLedgers(File(folder.root, "ledgers")).forDocument(DocumentId("Čačak")).unsavedCount.value)
    }
}
