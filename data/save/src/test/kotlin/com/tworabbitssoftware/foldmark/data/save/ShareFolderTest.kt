// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The folder of Share's temporary copies (F-73): deleted after 24 hours at most, and it is the only thing that sweep ever removes. */
class ShareFolderTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = System.currentTimeMillis()
    private val hour = 3_600_000L

    private fun folder(root: File = File(tmp.root, "cache/share")) = ShareFolder(root, clock = { now })

    private fun made(f: ShareFolder, name: String = "Cacak.pdf"): File = f.newFile(name).also {
        it.writeBytes(byteArrayOf(1, 2, 3))
        it.setLastModified(now) // the files carry the clock of the test, not the real one
        it.parentFile.setLastModified(now)
    }

    @Test fun aTemporaryCopyIsKeptForLessThan24HoursAndRemovedAfterwards() {
        val f = folder()
        val copy = made(f)
        now += 23 * hour + 59 * 60_000
        assertEquals(0, f.sweep())
        assertTrue("still there after 23 hours 59 minutes", copy.isFile)
        now += 2 * 60_000
        assertEquals(1, f.sweep())
        assertFalse("gone after more than 24 hours", copy.exists())
        assertFalse("and so is its folder", copy.parentFile.exists())
    }

    @Test fun aNewCopyIsNotRemovedBecauseAnOlderOneIs() {
        val f = folder()
        val old = made(f, "old.pdf")
        now += 25 * hour
        val fresh = made(f, "fresh.pdf")
        assertEquals(1, f.sweep())
        assertFalse(old.exists())
        assertTrue(fresh.isFile)
    }

    @Test fun theSweepRemovesNothingOutsideItsOwnFolder() {
        val root = File(tmp.root, "cache/share")
        val f = folder(root)
        val copy = made(f)
        // the user's and the app's files next to it, as old as anything
        val sibling = File(tmp.root, "cache/other.bin").also { it.writeBytes(byteArrayOf(9)); it.setLastModified(now - 1000 * hour) }
        val doc = File(tmp.root, "files/foldmark/docs/doc-1/save/backup.bin").also { it.parentFile.mkdirs(); it.writeBytes(byteArrayOf(8)); it.setLastModified(now - 1000 * hour) }
        val user = File(tmp.root, "Documents/Cacak.pdf").also { it.parentFile.mkdirs(); it.writeBytes(byteArrayOf(7)); it.setLastModified(now - 1000 * hour) }
        now += 48 * hour
        assertEquals(1, f.sweep())
        assertFalse(copy.exists())
        assertTrue(sibling.isFile)
        assertTrue(doc.isFile)
        assertTrue(user.isFile)
        assertTrue("the folder itself stays", root.isDirectory)
    }

    @Test fun aSweepOfAFolderThatIsNotThereDoesNothing() {
        assertEquals(0, folder(File(tmp.root, "nothing-here")).sweep())
    }

    @Test fun theNameTheReceivingAppSeesIsTheFilesOwnAndIsMadeSafe() {
        assertEquals("Čačak Ćuprija Đurđevdan Šabac Žabalj.pdf", ShareFolder.safeName("Čačak Ćuprija Đurđevdan Šabac Žabalj.pdf"))
        assertEquals("Cacak.pdf", ShareFolder.safeName("Cacak"))
        assertEquals("Cacak.pdf", ShareFolder.safeName("Cacak.PDF"))
        assertEquals("document.pdf", ShareFolder.safeName(null))
        assertEquals("document.pdf", ShareFolder.safeName("  ...  "))
        assertEquals("a_b_c_d.pdf", ShareFolder.safeName("a/b\\c:d.pdf"))
        assertEquals("_.._.pdf", ShareFolder.safeName("../../.."))
        assertTrue(ShareFolder.safeName("x".repeat(500)).length <= 104)
        // WO-28 (F-98): Share sends the file itself, so a file of another format that the app opens keeps its own extension and does not become a PDF by name
        assertEquals("Cacak Cuprija.epub", ShareFolder.safeName("Cacak Cuprija.epub"))
        assertEquals("Sabac.DOCX", ShareFolder.safeName("Sabac.DOCX"))
        assertEquals("Zabalj.png", ShareFolder.safeName("Zabalj.png"))
        assertEquals("a name with another extension is still a PDF by name", "Valjevo.odt.pdf", ShareFolder.safeName("Valjevo.odt"))
        assertEquals("a_b.epub", ShareFolder.safeName("a/b.epub"))
        // a long name keeps its ending (NIT-2, cycle 65): it is the stem that is cut
        val longEpub = ShareFolder.safeName("x".repeat(500) + ".epub")
        assertTrue("a long e-book name still ends in .epub: $longEpub", longEpub.endsWith(".epub") && longEpub.length <= 104)
        val longDocx = ShareFolder.safeName("y".repeat(500) + ".DOCX")
        assertTrue("the extension is kept as it was written: $longDocx", longDocx.endsWith(".DOCX") && longDocx.length == 104)
        assertTrue("a long PDF name still ends in .pdf", ShareFolder.safeName("z".repeat(500) + ".pdf").let { it.endsWith(".pdf") && it.length <= 104 })
        // and it is at most 255 bytes: three bytes to a letter would pass that within 104 letters
        val wide = ShareFolder.safeName("\u4E2D".repeat(200) + ".epub")
        assertTrue("under 255 bytes: ${wide.toByteArray().size}", wide.toByteArray().size <= 255 && wide.endsWith(".epub"))
        val emoji = ShareFolder.safeName("\uD83D\uDCD6".repeat(100) + ".txt") // a letter of two chars: never cut in the middle
        assertTrue("not cut in the middle of a letter: $emoji", emoji.endsWith(".txt") && emoji.toByteArray().size <= 255 && emoji.dropLast(4).all { it.isHighSurrogate() || it.isLowSurrogate() } && emoji.dropLast(4).length % 2 == 0)
    }

    @Test fun twoCopiesOfTheSameNameDoNotMeet() {
        val f = folder()
        val a = made(f)
        val b = made(f)
        assertEquals(a.name, b.name)
        assertFalse(a.parentFile == b.parentFile)
        assertTrue(a.isFile && b.isFile)
    }

    // ---------------------------------------------------------------- a file that is not a PDF is never shared as name.pdf (cycle 66)

    @Test fun `another format keeps its own ending, and a name with none gets none, never pdf`() {
        assertEquals("Zabalj", ShareFolder.safeName("Zabalj", forPdf = false))
        assertEquals("Cacak Cuprija.epub", ShareFolder.safeName("Cacak Cuprija.epub", forPdf = false))
        assertEquals("Sabac.DOCX", ShareFolder.safeName("Sabac.DOCX", forPdf = false))
        assertEquals("a .pdf that is not one is not kept", "Cacak", ShareFolder.safeName("Cacak.pdf", forPdf = false))
        assertEquals("document", ShareFolder.safeName(null, forPdf = false))
        assertEquals("document", ShareFolder.safeName("  ...  ", forPdf = false))
        assertEquals("a_b", ShareFolder.safeName("a/b", forPdf = false))
        assertEquals("and a PDF is a PDF", "Zabalj.pdf", ShareFolder.safeName("Zabalj"))
        assertTrue(ShareFolder.safeName("x".repeat(500), forPdf = false).length <= 104)
    }

    @Test fun `a copy with no ending gets the ending of its type once the type is known`() {
        val folder = ShareFolder(java.io.File(tmp.root, "share"))
        fun copy(name: String) = folder.newFile(name, forPdf = false).also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals("Zabalj.jpg", ShareFolder.endedFor(copy("Zabalj"), "image/jpeg").name)
        assertEquals("Cacak.epub", ShareFolder.endedFor(copy("Cacak"), "application/epub+zip").name)
        assertEquals("an Office file of unknown kind: no ending", "Ljig", ShareFolder.endedFor(copy("Ljig"), "application/octet-stream").name)
        assertEquals("a name that has an ending keeps it", "Sabac.png", ShareFolder.endedFor(copy("Sabac.png"), "image/jpeg").name)
        assertEquals("a PDF is not touched", "Cuprija", ShareFolder.endedFor(copy("Cuprija"), "application/pdf").name.removeSuffix(".pdf"))
        val renamed = ShareFolder.endedFor(copy("Valjevo"), "image/png")
        assertTrue("the renamed file is the file the sheet is given, in its own folder", renamed.exists() && renamed.name == "Valjevo.png" && renamed.readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        val long = ShareFolder.endedFor(copy("x".repeat(500)), "image/jpeg").name
        assertTrue("a long name keeps the ending it is given: $long", long.endsWith(".jpg") && long.length <= 104)
    }
}
