// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.Bookmark
import com.tworabbitssoftware.foldmark.core.model.BookmarkAdd
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.core.model.BookmarkTotals
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The bookmarks of each file (F-21): in page order, one per page, names that keep every character, the 80 and 500 limits, and a file that is missing, damaged or cut reading as described. */
class FileBookmarksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir get() = File(tmp.root, "bookmarks")
    private fun store() = FileBookmarks(dir)
    private val lease = DocumentId("doc-lease")
    private val other = DocumentId("doc-other")

    @Test fun bookmarksComeBackInPageOrderWhateverTheOrderTheyWereAddedIn() {
        val s = store()
        for (page in listOf(4, 29, 11)) assertEquals(BookmarkAdd.Added, s.add(lease, page, 40))
        assertEquals(listOf(4, 11, 29), s.list(lease).bookmarks.map { it.page })
        assertTrue(s.list(lease).bookmarks.all { it.name == null && it.pageCountThen == 40 })
    }

    @Test fun aPageHasOneBookmarkOnly() {
        val s = store()
        s.add(lease, 29, 40)
        s.rename(lease, 29, "Chapter one")
        assertEquals(BookmarkAdd.AlreadyThere, s.add(lease, 29, 40))
        assertEquals(listOf(Bookmark(29, "Chapter one", 40)), s.list(lease).bookmarks)
    }

    @Test fun eachFileHasItsOwnBookmarksAndTheyOutliveTheStoreObject() {
        store().apply { add(lease, 1, 10); add(other, 2, 10) }
        val again = store()
        assertEquals(listOf(1), again.list(lease).bookmarks.map { it.page })
        assertEquals(listOf(2), again.list(other).bookmarks.map { it.page })
    }

    @Test fun removingABookmarkTakesOnlyThatOne() {
        val s = store()
        s.add(lease, 1, 10)
        s.add(lease, 2, 10)
        assertTrue(s.remove(lease, 1))
        assertFalse(s.remove(lease, 1))
        assertEquals(listOf(2), s.list(lease).bookmarks.map { it.page })
        assertTrue(s.remove(lease, 2))
        assertFalse(File(dir, "doc-lease.bm").exists())
    }

    @Test fun namesKeepEveryCharacterIncludingBarsAndTheLettersOfThePlaceNames() {
        val s = store()
        val names = listOf("a|b|c", "Čačak Ćuprija Đurđevdan Šabac Žabalj", "x=y", "back\\slash and \\n text", "tab\tinside")
        names.forEachIndexed { n, name ->
            s.add(lease, n, 10)
            assertTrue(s.rename(lease, n, name))
        }
        assertEquals(names, store().list(lease).bookmarks.map { it.name })
    }

    @Test fun lineBreaksInANameBecomeSpacesAndTheEndsAreTrimmed() {
        val s = store()
        s.add(lease, 3, 10)
        s.rename(lease, 3, "  Schedule\nA\r\nand B \n")
        assertEquals("Schedule A and B", s.list(lease).bookmarks.single().name)
    }

    @Test fun anEmptyNameRemovesTheName() {
        val s = store()
        s.add(lease, 3, 10)
        s.rename(lease, 3, "Chapter one")
        assertTrue(s.rename(lease, 3, "  \n "))
        assertNull(s.list(lease).bookmarks.single().name)
    }

    @Test fun aNameIsCutAtEightyCharacters() {
        val s = store()
        s.add(lease, 3, 10)
        s.rename(lease, 3, "x".repeat(200))
        assertEquals(80, s.list(lease).bookmarks.single().name!!.length)
        assertEquals("x".repeat(80), BookmarkStore.cleanName("x".repeat(81)))
        assertEquals("x".repeat(80), BookmarkStore.cleanName("x".repeat(80)))
    }

    @Test fun renamingAPageWithoutABookmarkChangesNothing() {
        val s = store()
        assertFalse(s.rename(lease, 3, "Chapter one"))
        assertTrue(s.list(lease).bookmarks.isEmpty())
        assertFalse(dir.resolve("doc-lease.bm").exists())
    }

    @Test fun aFileTakesFiveHundredBookmarksAndNoMore() {
        val s = store()
        for (page in 0 until 500) assertEquals(BookmarkAdd.Added, s.add(lease, page, 900))
        assertEquals(BookmarkAdd.Full, s.add(lease, 700, 900))
        assertEquals(BookmarkAdd.AlreadyThere, s.add(lease, 7, 900))
        assertEquals(500, store().list(lease).bookmarks.size)
        s.remove(lease, 0)
        assertEquals(BookmarkAdd.Added, s.add(lease, 700, 900))
    }

    @Test fun aMissingFileIsAnEmptyListAndNothingIsWrong() {
        val list = store().list(lease)
        assertTrue(list.bookmarks.isEmpty())
        assertFalse(list.unreadable)
    }

    @Test fun aDamagedHeaderReadsAsEmptyAndUnreadableAndTheNewestIsKeptAside() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("this is not a bookmarks file\n")
        val s = store()
        val list = s.list(lease)
        assertTrue(list.bookmarks.isEmpty())
        assertTrue(list.unreadable)
        assertFalse(File(dir, "doc-lease.bm").exists())
        assertEquals("this is not a bookmarks file\n", File(dir, "doc-lease.bm.damaged").readText())
        // a second damaged file replaces the one kept aside: the newest is the one kept
        File(dir, "doc-lease.bm").writeText("another bad one\n")
        assertTrue(store().list(lease).unreadable)
        assertFalse(File(dir, "doc-lease.bm").exists())
        assertEquals("another bad one\n", File(dir, "doc-lease.bm.damaged").readText())
    }

    @Test fun aNewBookmarkCanBeAddedAfterTheFileWasDamagedAndThenItReadsAgain() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("foldmark-kv 1\nformat=1\nb.0=zero 10 x\nend=1\n")
        val s = store()
        assertTrue(s.list(lease).unreadable)
        assertEquals(BookmarkAdd.Added, s.add(lease, 5, 10))
        val list = s.list(lease)
        assertFalse(list.unreadable)
        assertEquals(listOf(5), list.bookmarks.map { it.page })
    }

    @Test fun aFileCutAtALineReadsAsUnreadable() {
        val s = store()
        s.add(lease, 1, 10)
        s.add(lease, 2, 10)
        val file = File(dir, "doc-lease.bm")
        val text = file.readText()
        // the last line (end=1) is lost, as when a write was cut at a line
        file.writeText(text.removeSuffix("end=1\n"))
        assertTrue(store().list(lease).unreadable)
        // cut in the middle of a line
        file.writeText("foldmark-kv 1\nformat=1\nb.0=1 10 ")
        assertTrue(FileBookmarks(dir).list(lease).unreadable)
    }

    @Test fun aFormatThisVersionDoesNotKnowReadsAsUnreadable() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("foldmark-kv 1\nformat=2\nb.0=1 10 x\nend=1\n")
        assertTrue(store().list(lease).unreadable)
    }

    @Test fun savingACopyGivesTheCopyTheBookmarksAndTheOriginalKeepsItsOwn() {
        val s = store()
        s.add(lease, 1, 10)
        s.rename(lease, 1, "Chapter one")
        s.add(lease, 7, 10)
        s.add(other, 3, 10)
        s.copy(lease, other)
        assertEquals(listOf(Bookmark(1, "Chapter one", 10), Bookmark(7, null, 10)), s.list(other).bookmarks)
        assertEquals(listOf(Bookmark(1, "Chapter one", 10), Bookmark(7, null, 10)), s.list(lease).bookmarks)
    }

    @Test fun aCopyWrittenOverAFileThatHasBookmarksGetsTheOriginalsAndNotAMixOfBoth() {
        val s = store()
        s.add(lease, 1, 10)
        s.add(other, 3, 10)
        s.add(other, 5, 10)
        s.copy(lease, other)
        assertEquals(listOf(1), s.list(other).bookmarks.map { it.page })
        assertEquals(listOf(1), s.list(lease).bookmarks.map { it.page })
    }

    @Test fun aCopyOfAFileWithoutBookmarksLeavesTheCopyWithNone() {
        val s = store()
        s.add(other, 3, 10)
        s.copy(lease, other)
        assertTrue(s.list(other).bookmarks.isEmpty())
        assertFalse(File(dir, "doc-other.bm").exists())
    }

    @Test fun twoWindowsAddingAtTheSameTimeLoseNoBookmark() {
        val s = store()
        val start = java.util.concurrent.CountDownLatch(1)
        val threads = (0 until 4).map { w ->
            Thread {
                start.await()
                for (n in 0 until 50) s.add(lease, w * 50 + n, 400)
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals((0 until 200).toList(), s.list(lease).bookmarks.map { it.page })
    }

    @Test fun atTheLimitAPageThatHasABookmarkCanStillBeRemovedAndAnotherPageIsRefused() {
        val s = store()
        for (page in 0 until BookmarkStore.MAX_PER_FILE) s.add(lease, page, 600)
        assertEquals(BookmarkAdd.Full, s.add(lease, 500, 600))
        assertTrue(s.remove(lease, 7))
        assertEquals(BookmarkStore.MAX_PER_FILE - 1, s.list(lease).bookmarks.size)
        assertEquals(BookmarkAdd.Added, s.add(lease, 500, 600))
    }

    /** The review's MINOR-1: Settings counts first (it reads every file), and the tab must still say the file could not be read. */
    @Test fun aDamagedFileFoundBySettingsFirstIsStillSaidToBeUnreadableByTheTab() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("this is not a bookmarks file\n")
        val s = store()
        assertEquals("a set-aside file is no bookmark, but it is counted as one set aside", BookmarkTotals(0, 0, setAside = 1), s.totals())
        assertTrue(File(dir, "doc-lease.bm.damaged").exists())
        val list = s.list(lease)
        assertTrue("the tab says it", list.unreadable)
        assertTrue(list.bookmarks.isEmpty())
    }

    @Test fun anAddOrARenameThatFindsADamagedFileFirstDoesNotHideItFromTheTabEither() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("this is not a bookmarks file\n")
        val s = store()
        assertFalse(s.remove(lease, 3)) // reads the file: it is set aside there
        assertTrue(s.list(lease).unreadable)
    }

    @Test fun aDamagedFileSetAsideBeforeARestartIsStillSaidToBeUnreadableUntilABookmarkIsWritten() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("this is not a bookmarks file\n")
        assertTrue(store().list(lease).unreadable) // found and set aside
        val afterRestart = store() // a new object on the same folder: nothing in memory
        assertTrue("the set-aside file answers", afterRestart.list(lease).unreadable)
        assertEquals(BookmarkAdd.Added, afterRestart.add(lease, 4, 10))
        assertFalse(afterRestart.list(lease).unreadable)
        assertFalse("also after another restart", store().list(lease).unreadable)
        // the last bookmark removed: the set-aside file must not bring the line back
        assertTrue(afterRestart.remove(lease, 4))
        assertFalse(afterRestart.list(lease).unreadable)
        assertFalse("also after a restart", store().list(lease).unreadable)
        assertTrue("the damaged file is still kept aside", File(dir, "doc-lease.bm.damaged").exists())
        assertEquals(BookmarkTotals(0, 0, setAside = 1), store().totals())
    }

    @Test fun aFileThatWasNeverDamagedLeavesNoFileWhenItsLastBookmarkIsRemoved() {
        val s = store()
        s.add(lease, 4, 10)
        s.remove(lease, 4)
        assertFalse(File(dir, "doc-lease.bm").exists())
        assertFalse(s.list(lease).unreadable)
    }

    /** The review's NIT-6: a cut at 80 characters must not leave half an emoji (it became a "?" on disk). */
    @Test fun aNameCutAtEightyCharactersNeverSplitsAnEmoji() {
        val letters = "a".repeat(79)
        val emoji = "\uD83D\uDE00"
        assertEquals(letters, BookmarkStore.cleanName(letters + emoji + "z"))
        assertEquals(letters, BookmarkStore.cutToMaxName(letters + emoji))
        assertEquals("a".repeat(78) + emoji, BookmarkStore.cleanName("a".repeat(78) + emoji + "zzz"))
        assertEquals("a".repeat(80), BookmarkStore.cleanName("a".repeat(100)))
        val s = store()
        s.add(lease, 1, 10)
        s.rename(lease, 1, letters + emoji)
        assertEquals(letters, store().list(lease).bookmarks.single().name)
        assertFalse("no question mark on disk", File(dir, "doc-lease.bm").readText().contains('?'))
    }

    /** The review's NIT-7: the bookmarks of a retired document go with it (Settings must not count what nobody can reach). */
    @Test fun forgettingADocumentRemovesItsBookmarksAndItsSetAsideFileAndLeavesTheOthers() {
        val s = store()
        s.add(lease, 1, 10)
        s.add(other, 2, 10)
        dir.mkdirs()
        File(dir, "doc-lease.bm.damaged").writeText("old")
        s.forget(lease)
        assertFalse(File(dir, "doc-lease.bm").exists())
        assertFalse(File(dir, "doc-lease.bm.damaged").exists())
        assertEquals(BookmarkTotals(1, 1), s.totals())
        s.forget(lease) // nothing to forget is not a failure
        assertEquals(listOf(2), s.list(other).bookmarks.map { it.page })
    }

    /** The review's NIT-3 (Find file, two documents of one file): the one that keeps the file gets the retired one's bookmarks when it has none, and keeps its own when it has some. The retired one is forgotten either way. */
    @Test fun aRetiredDocumentHandsItsBookmarksToTheOneThatKeepsTheFileOnlyWhenThatHasNone() {
        val s = store()
        s.add(lease, 2, 10)
        s.rename(lease, 2, "Šabac")
        s.add(lease, 5, 10)
        s.handOver(lease, other) // other has none: it gets them
        assertEquals(listOf(Bookmark(2, "Šabac", 10), Bookmark(5, null, 10)), s.list(other).bookmarks)
        assertTrue("the retired one is forgotten", s.list(lease).bookmarks.isEmpty())
        assertFalse(File(dir, "doc-lease.bm").exists())

        val third = DocumentId("doc-third")
        s.add(third, 9, 10) // the one that keeps the file has some of its own
        s.add(lease, 1, 10)
        s.handOver(lease, third)
        assertEquals("its own stay as they are, nothing is mixed in", listOf(9), s.list(third).bookmarks.map { it.page })
        assertTrue("the retired one is forgotten", s.list(lease).bookmarks.isEmpty())
    }

    @Test fun aRetiredDocumentWithoutBookmarksHandsOnNothingAndTheKeeperIsLeftAlone() {
        val s = store()
        s.add(other, 3, 10)
        s.handOver(lease, other)
        assertEquals(listOf(3), s.list(other).bookmarks.map { it.page })
        s.handOver(lease, DocumentId("doc-empty")) // nothing to hand over, nothing to forget: not a failure
        assertEquals(BookmarkTotals(1, 1), s.totals())
    }

    /** The review's NIT-2: a set-aside file alone must be deletable from Settings: it is counted (not as a bookmark), and Delete all removes it. */
    @Test fun aSetAsideFileAloneIsCountedAndDeleteAllRemovesIt() {
        dir.mkdirs()
        File(dir, "doc-lease.bm").writeText("this is not a bookmarks file\n")
        val s = store()
        assertEquals(BookmarkTotals(0, 0, setAside = 1), s.totals())
        assertTrue(File(dir, "doc-lease.bm.damaged").exists())
        s.deleteAll()
        assertEquals(BookmarkTotals(0, 0, setAside = 0), s.totals())
        assertTrue("nothing is left in the folder", dir.listFiles().orEmpty().isEmpty())
        assertFalse("and the tab no longer says it", store().list(lease).unreadable)
    }

    /** MINOR-7: the store's file is named by the document id and holds the bookmarks only: no address and no file name (bookmarks stay after "Clear recent files"). */
    @Test fun theStoredBytesHoldNoAddressAndNoFileName() {
        val id = DocumentId("doc-0123456789abcdef01234567")
        val s = store()
        s.add(id, 4, 12)
        s.add(id, 9, 12)
        s.rename(id, 9, "Čačak Ćuprija Đurđevdan Šabac Žabalj")
        val files = dir.listFiles().orEmpty().map { it.name }
        assertEquals("one file, named by the id and nothing else", listOf("doc-0123456789abcdef01234567.bm"), files)
        val text = File(dir, files.single()).readText(Charsets.UTF_8)
        val lines = text.lines().filter { it.isNotEmpty() }
        assertTrue("the lines are the marks and the bookmarks only: $lines", lines.all { it == "foldmark-kv 1" || it == "format=1" || it == "end=1" || Regex("""b\.\d+=\d+ \d+ .*""").matches(it) })
        assertEquals(2, lines.count { it.startsWith("b.") })
        for (word in listOf("://", "content:", "file:", "/", "\\", ".pdf", ".xps", ".cbz", "storage", "Download", "document/", "authority")) {
            assertFalse("the stored bytes hold '$word': $text", text.contains(word))
        }
    }

    @Test fun theTotalsCountBookmarksAndFilesAndDeleteAllEmptiesBoth() {
        val s = store()
        assertEquals(BookmarkTotals(0, 0), s.totals())
        s.add(lease, 1, 10); s.add(lease, 2, 10); s.add(other, 3, 10)
        assertEquals(BookmarkTotals(3, 2), s.totals())
        s.remove(other, 3)
        assertEquals(BookmarkTotals(2, 1), s.totals())
        s.add(other, 3, 10)
        s.deleteAll()
        assertEquals(BookmarkTotals(0, 0), s.totals())
        assertTrue(s.list(lease).bookmarks.isEmpty())
        assertTrue(s.list(other).bookmarks.isEmpty())
    }

    @Test fun aBookmarkOfTheFileKeepsThePageCountItWasMadeAt() {
        val s = store()
        s.add(lease, 39, 40)
        assertEquals(40, store().list(lease).bookmarks.single().pageCountThen)
    }

    @Test fun noTemporaryFileIsLeftBehind() {
        val s = store()
        s.add(lease, 1, 10)
        s.rename(lease, 1, "x")
        assertEquals(listOf("doc-lease.bm"), dir.list()!!.toList())
    }
}
