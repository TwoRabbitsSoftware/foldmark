// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.SaveOutcome
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The saved signatures (F-51): up to five, kept as files of their own, drawn ones with their strokes, typed ones with their name and style, deletable; a damaged file does not break the list. */
class FileSignatureStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = FileSignatureStore(File(tmp.root, "signatures"))

    private val drawn = SignatureArt.Drawn(listOf(listOf(StrokePoint(10f, 20f), StrokePoint(30.5f, 40.2f)), listOf(StrokePoint(100f, 100f))))
    private val typed = SignatureArt.Typed("Čačak Ćuprija", TypeStyle.Caveat)

    @Test fun aDrawnAndATypedSignatureAreKeptAndReadBackAfterARestart() {
        val first = store()
        val a = first.save(SignatureKind.Signature, drawn) as SaveOutcome.Saved
        val b = first.save(SignatureKind.Initials, typed) as SaveOutcome.Saved
        val restarted = store().list() // what the next start reads
        assertEquals(listOf(a.signature.id, b.signature.id), restarted.map { it.id })
        assertEquals(SignatureKind.Signature, restarted[0].kind)
        assertEquals(SignatureKind.Initials, restarted[1].kind)
        assertEquals("the strokes, to a tenth of a unit", drawn, restarted[0].art)
        assertEquals("the name with its letters and its style", typed, restarted[1].art)
    }

    @Test fun nothingIsKeptByDefaultAndTheFolderIsMadeWhenNeeded() {
        val s = store()
        assertTrue(s.list().isEmpty())
        assertFalse(File(tmp.root, "signatures").exists())
        assertTrue(s.save(SignatureKind.Signature, typed) is SaveOutcome.Saved)
        assertTrue(File(tmp.root, "signatures").isDirectory)
    }

    @Test fun aSixthSignatureIsRefusedWithFullAndInitialsCountToo() {
        val s = store()
        repeat(3) { assertTrue(s.save(SignatureKind.Signature, typed) is SaveOutcome.Saved) }
        repeat(2) { assertTrue(s.save(SignatureKind.Initials, typed) is SaveOutcome.Saved) }
        assertEquals(SignatureStore.MAX_SAVED, s.list().size)
        assertEquals(SaveOutcome.Full, s.save(SignatureKind.Signature, drawn))
        assertEquals(SaveOutcome.Full, s.save(SignatureKind.Initials, drawn))
        assertEquals(5, s.list().size)
    }

    @Test fun deletingOneFreesARoomAndMovesTheVersion() {
        val s = store()
        val ids = (1..5).map { (s.save(SignatureKind.Signature, typed) as SaveOutcome.Saved).signature.id }
        val before = s.version.value
        assertTrue(s.delete(ids[2]))
        assertTrue(s.version.value > before)
        assertEquals(4, s.list().size)
        assertFalse(s.delete(ids[2]))
        assertTrue("a place is free again", s.save(SignatureKind.Signature, drawn) is SaveOutcome.Saved)
    }

    @Test fun anIdThatIsNotOneOfOursDeletesNothing() {
        val s = store()
        s.save(SignatureKind.Signature, typed)
        assertFalse(s.delete("../prefs"))
        assertFalse(s.delete(""))
        assertFalse(s.delete("s123"))
        assertEquals(1, s.list().size)
    }

    @Test fun deleteAllDeletesEveryFileOfTheFolder() {
        val s = store()
        repeat(3) { s.save(SignatureKind.Signature, typed) }
        File(tmp.root, "signatures/other.txt").writeText("not ours")
        assertTrue(s.deleteAll())
        assertTrue(s.list().isEmpty())
        assertEquals("nothing of the folder is left (it is the signatures' own)", 0, File(tmp.root, "signatures").listFiles().orEmpty().size)
    }

    /** MIN-1 of the review: a save writes `<id>.sig.tmp` and renames it; a kill between the two leaves a file that holds the signature. Delete must take it too. */
    @Test fun deleteAllAlsoRemovesALeftoverTempFile() {
        val s = store()
        val kept = (s.save(SignatureKind.Signature, typed) as SaveOutcome.Saved).signature
        val folder = File(tmp.root, "signatures")
        File(folder, kept.id + ".sig.tmp").writeText("foldmark-kv 1\nformat=1\nkind=signature\nadded=5\nsource=typed\ntext=Zabalj\nstyle=caveat\n") // cut by a kill, and whole as far as it goes
        File(folder, "s0123456789ab.sig.tmp").writeText("foldmark-kv 1\nformat=1\n") // the write of a signature that was never renamed
        assertTrue(s.deleteAll())
        assertEquals("not one file of a signature is left", emptyList<String>(), folder.listFiles().orEmpty().map { it.name })
    }

    @Test fun deleteOneAlsoRemovesItsLeftoverTempFileAndOnlyIts() {
        val s = store()
        val a = (s.save(SignatureKind.Signature, typed) as SaveOutcome.Saved).signature
        val b = (s.save(SignatureKind.Initials, drawn) as SaveOutcome.Saved).signature
        val folder = File(tmp.root, "signatures")
        File(folder, a.id + ".sig.tmp").writeText("a signature, as far as the write got")
        File(folder, b.id + ".sig.tmp").writeText("another one")
        assertTrue(s.delete(a.id))
        assertFalse(File(folder, a.id + ".sig").exists())
        assertFalse("the leftover of the deleted one is gone", File(folder, a.id + ".sig.tmp").exists())
        assertTrue("the other one's leftover is not this call's", File(folder, b.id + ".sig.tmp").exists())
    }

    @Test fun aLeftoverTempFileWithNoSignatureToItIsDeletedToo() {
        val s = store()
        val folder = File(tmp.root, "signatures").also { it.mkdirs() }
        File(folder, "s0123456789ab.sig.tmp").writeText("the write of a signature that was never kept")
        assertTrue(s.delete("s0123456789ab"))
        assertFalse(File(folder, "s0123456789ab.sig.tmp").exists())
    }

    /** The sweep: listing the signatures (every time the picker or S-06 is opened) removes the temp files that kills left behind. */
    @Test fun listingSweepsTheLeftoverTempFiles() {
        val s = store()
        val kept = (s.save(SignatureKind.Signature, typed) as SaveOutcome.Saved).signature
        val folder = File(tmp.root, "signatures")
        File(folder, kept.id + ".sig.tmp").writeText("x")
        File(folder, "s0123456789ab.sig.tmp").writeText("y")
        assertEquals(listOf(kept.id), s.list().map { it.id })
        assertEquals("the signature itself stays, its leftovers are gone", listOf(kept.id + ".sig"), folder.listFiles().orEmpty().map { it.name })
        assertEquals("and a new start does the same", listOf(kept.id), store().list().map { it.id })
    }

    @Test fun aDamagedOrForeignFileIsNotListedAndDoesNotBreakTheList() {
        val s = store()
        val good = (s.save(SignatureKind.Signature, typed) as SaveOutcome.Saved).signature
        val folder = File(tmp.root, "signatures")
        File(folder, "s000000000001.sig").writeBytes(byteArrayOf(0, 1, 2, 3))
        File(folder, "s000000000002.sig").writeText("foldmark-kv 1\nformat=1\nkind=signature\nadded=5\nsource=drawn\nstrokes=1,2 x,y\nend=1\n")
        File(folder, "s000000000003.sig").writeText("foldmark-kv 1\nformat=1\nkind=signature\nadded=5\nsource=typed\ntext=Zabalj\nstyle=comic_sans\nend=1\n")
        File(folder, "s000000000004.sig").writeText("foldmark-kv 1\nformat=1\nkind=signature\nadded=5\nsource=typed\ntext=Zabalj\nstyle=caveat\n") // cut: no end mark
        File(folder, "notes.sig").writeText("foldmark-kv 1\nformat=1\nend=1\n")
        assertEquals(listOf(good.id), s.list().map { it.id })
    }

    @Test fun aLongDrawingIsThinnedAndItsEndsAreKept() {
        val points = (0 until 9_000).map { StrokePoint(it % 1000f, 10f) }
        val s = store()
        val saved = (s.save(SignatureKind.Signature, SignatureArt.Drawn(listOf(points))) as SaveOutcome.Saved).signature
        val read = s.list().single().art as SignatureArt.Drawn
        assertTrue("thinned to about four thousand points", read.strokes.single().size <= 4_500)
        assertEquals(points.first(), read.strokes.single().first())
        assertEquals(points.last(), read.strokes.single().last())
        assertEquals(saved.id, s.list().single().id)
    }

    /** NIT-2 of the review of the follow-up: `listFiles()` is null on an I/O error; that is not "nothing to delete". */
    @Test fun deleteAllIsTrueWhenThereIsNoFolderAndFalseWhenItExistsButCannotBeListed() {
        assertTrue("no folder, nothing to delete", store().deleteAll())
        val folder = File(tmp.root, "signatures")
        folder.writeText("a file where the folder should be: it exists and cannot be listed")
        assertFalse("the folder exists and cannot be listed: its files may still be there", store().deleteAll())
    }

    @Test fun aFailedWriteIsFailedAndNothingIsKept() {
        val s = store()
        val folder = File(tmp.root, "signatures").also { it.mkdirs() }
        // a folder that cannot be written to (a test on a file system that ignores the flag ends here, with nothing to prove)
        folder.setWritable(false)
        val outcome = s.save(SignatureKind.Signature, typed)
        folder.setWritable(true)
        if (outcome is SaveOutcome.Saved) return
        assertEquals(SaveOutcome.Failed, outcome)
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }
}
