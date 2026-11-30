// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.RecentSearchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The recent searches of each file (Q-17, F-30): kept per file, newest first, the same words once, a limit, forgotten with the file, and safe against a missing, damaged or unwritable file. */
class FileRecentSearchesTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_000L
    private fun store(file: File = File(tmp.root, "searches.kv")) = FileRecentSearches(file) { now++ }
    private val lease = DocumentId("doc-lease")
    private val other = DocumentId("doc-other")

    @Test fun theSearchesOfAFileAreKeptNewestFirstWithTheirTimes() {
        val s = store()
        s.add(lease, "deposit")
        s.add(lease, "notice")
        s.add(lease, "Schedule A")
        assertEquals(listOf("Schedule A", "notice", "deposit"), s.recent(lease).map { it.query })
        assertEquals(listOf(1_002L, 1_001L, 1_000L), s.recent(lease).map { it.atMillis })
    }

    @Test fun eachFileHasItsOwnSearches() {
        val s = store()
        s.add(lease, "deposit")
        s.add(other, "Čačak Ćuprija Đurđevdan Šabac Žabalj")
        assertEquals(listOf("deposit"), s.recent(lease).map { it.query })
        assertEquals(listOf("Čačak Ćuprija Đurđevdan Šabac Žabalj"), s.recent(other).map { it.query })
    }

    @Test fun theSameWordsAgainGoToTheTopOnceAndBlankWordsAreIgnored() {
        val s = store()
        s.add(lease, "deposit")
        s.add(lease, "notice")
        s.add(lease, "  Deposit ")
        s.add(lease, "   ")
        s.add(lease, "")
        assertEquals(listOf("Deposit", "notice"), s.recent(lease).map { it.query })
    }

    @Test fun onlyTheNewestFewAreKept() {
        val s = store()
        for (n in 1..RecentSearchStore.MAX_PER_FILE + 3) s.add(lease, "word $n")
        val kept = s.recent(lease).map { it.query }
        assertEquals(RecentSearchStore.MAX_PER_FILE, kept.size)
        assertEquals("word ${RecentSearchStore.MAX_PER_FILE + 3}", kept.first())
        assertTrue("the oldest went", "word 1" !in kept)
    }

    @Test fun theSearchesSurviveANewObjectOverTheSameFileAndAreForgottenWithTheirFileOnly() {
        val file = File(tmp.root, "searches.kv")
        store(file).also { it.add(lease, "deposit"); it.add(other, "rent") }
        val again = store(file)
        assertEquals(listOf("deposit"), again.recent(lease).map { it.query })
        again.forget(lease)
        assertEquals(emptyList<String>(), again.recent(lease).map { it.query })
        assertEquals(listOf("rent"), store(file).recent(other).map { it.query })
        again.forget(lease) // nothing to forget: no failure
    }

    @Test fun theSearchesOfFilesThatLeftTheListAreForgottenAndTheOthersStay() {
        val s = store()
        val third = DocumentId("doc-third")
        s.add(lease, "deposit")
        s.add(other, "rent")
        s.add(third, "notice")
        s.retainOnly(listOf(lease, third))
        assertEquals(listOf("deposit"), s.recent(lease).map { it.query })
        assertEquals(emptyList<String>(), s.recent(other).map { it.query })
        assertEquals(listOf("notice"), s.recent(third).map { it.query })
        s.retainOnly(listOf(lease, third)) // nothing more to forget: no failure
        s.retainOnly(emptyList())
        assertEquals(emptyList<String>(), s.recent(lease).map { it.query })
    }

    @Test fun aMissingOrDamagedFileHasNoSearchesAndTheNextAddRepairsIt() {
        val file = File(tmp.root, "searches.kv")
        assertEquals(emptyList<String>(), store(file).recent(lease).map { it.query })
        file.writeText("this is not a searches file")
        val s = store(file)
        assertEquals(emptyList<String>(), s.recent(lease).map { it.query })
        s.add(lease, "deposit")
        assertEquals(listOf("deposit"), store(file).recent(lease).map { it.query })
    }

    @Test fun aWriteThatFailsThrowsAndLeavesTheSearchesAsTheyWere() {
        val blocker = tmp.newFile("blocker") // a file where the folder of the searches should be: the write cannot make its folder
        val s = store(File(blocker, "searches.kv"))
        var failed = false
        try {
            s.add(lease, "deposit")
        } catch (_: IOException) {
            failed = true
        }
        assertTrue("the failure reaches the caller", failed)
        assertEquals(emptyList<String>(), s.recent(lease).map { it.query })
    }
}
