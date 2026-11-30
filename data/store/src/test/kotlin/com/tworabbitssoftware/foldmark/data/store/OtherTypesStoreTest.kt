// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * WO-28 phase A (F-98), the stores: Home's badge needs the format of each entry kept, the text size is one app-wide setting that survives a restart, and the Office notice is remembered once per document.
 * File names are place names.
 */
class OtherTypesStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(file: File = File(tmp.root, "recent.kv")) = RecentStore(file, GrantKeeper { }, WorkProbe { WorkState.Clean }, DraftKeeper { true })

    private fun entry(n: Int, format: DocumentFormat) = RecentEntry(DocumentId("doc-$n"), "content://example/document/$n", "Čačak $n", "Downloads", 0L, format = format)

    // ---------------------------------------------------------------- the format of an entry (Home's badge)

    @Test fun `the format of each entry survives a new object over the same file`() {
        val s = store()
        s.record(entry(1, DocumentFormat.Epub))
        s.record(entry(2, DocumentFormat.Office))
        s.record(entry(3, DocumentFormat.Pdf))
        val again = store().entries().associate { it.id.value to it.format }
        assertEquals(mapOf("doc-1" to DocumentFormat.Epub, "doc-2" to DocumentFormat.Office, "doc-3" to DocumentFormat.Pdf), again)
    }

    @Test fun `an entry kept before the format was stored, or with a name this version does not know, is a PDF with no badge`() {
        val file = File(tmp.root, "recent.kv")
        store(file).record(entry(1, DocumentFormat.Epub))
        // the file as an older version wrote it: no format line; and as a newer one might: a name nobody here knows
        file.writeText(file.readText().lines().filterNot { it.contains(".format") }.joinToString("\n"))
        assertEquals(DocumentFormat.Pdf, store(file).entries().single().format)
        store(file).record(entry(2, DocumentFormat.Image))
        file.writeText(file.readText().replace(".format=Image", ".format=Hologram"))
        assertEquals(DocumentFormat.Pdf, store(file).entry(DocumentId("doc-2"))!!.format)
    }

    @Test fun `a PDF has no badge and every other format has one`() {
        assertEquals(null, DocumentFormat.Pdf.badge)
        for (f in DocumentFormat.entries.filter { it != DocumentFormat.Pdf }) assertTrue("$f", !f.badge.isNullOrBlank())
    }

    // ---------------------------------------------------------------- the text size

    @Test fun `the text size is 100 until it is set, and kept after a restart`() {
        val file = File(tmp.root, "prefs.kv")
        assertEquals(100, RecentPrefs(file).textSizePercent)
        RecentPrefs(file).textSizePercent = 150
        assertEquals("a new object over the same file, as after a restart", 150, RecentPrefs(file).textSizePercent)
        RecentPrefs(file).textSizePercent = 80
        assertEquals(80, RecentPrefs(file).textSizePercent)
    }

    @Test fun `a value that is no step reads as 100, and a value written that is no step is not kept`() {
        val file = File(tmp.root, "prefs.kv")
        val p = RecentPrefs(file)
        p.textSizePercent = 130
        file.writeText(file.readText().replace("text_size_percent=130", "text_size_percent=999"))
        assertEquals(100, RecentPrefs(file).textSizePercent)
        p.textSizePercent = 101
        assertEquals(100, RecentPrefs(file).textSizePercent)
    }

    @Test fun `Reset all settings puts the text size back to 100`() {
        val file = File(tmp.root, "prefs.kv")
        val p = RecentPrefs(file)
        p.textSizePercent = 200
        p.resetAll()
        assertEquals(100, p.textSizePercent)
        assertEquals(100, RecentPrefs(file).textSizePercent)
    }

    // ---------------------------------------------------------------- the Office notice

    @Test fun `the Office notice is remembered per document and survives a restart`() {
        val file = File(tmp.root, "office.kv")
        val a = OfficeNotices(file)
        assertFalse(a.wasShown(DocumentId("doc-1")))
        a.markShown(DocumentId("doc-1"))
        assertTrue(a.wasShown(DocumentId("doc-1")))
        assertFalse("another document has its own", a.wasShown(DocumentId("doc-2")))
        assertTrue("a new object over the same file", OfficeNotices(file).wasShown(DocumentId("doc-1")))
        a.markShown(DocumentId("doc-1")) // again: nothing changes
        assertEquals(1, file.readLines().count { it.startsWith("0=") })
    }

    @Test fun `a damaged Office notice file says never shown, and the newest documents are the ones remembered`() {
        val file = File(tmp.root, "office.kv")
        file.writeText("not our file\n")
        val n = OfficeNotices(file)
        assertFalse(n.wasShown(DocumentId("doc-1")))
        for (i in 0 until OfficeNotices.LIMIT + 5) n.markShown(DocumentId("doc-$i"))
        assertFalse("the oldest went", n.wasShown(DocumentId("doc-0")))
        assertTrue(n.wasShown(DocumentId("doc-${OfficeNotices.LIMIT + 4}")))
    }

    @Test fun `clearing the Office notices makes the notice come again for a file seen before, and a new one is remembered after`() {
        val file = File(tmp.root, "office-notices.kv")
        val notices = OfficeNotices(file)
        notices.markShown(DocumentId("doc-1"))
        notices.markShown(DocumentId("doc-2"))
        assertTrue(notices.wasShown(DocumentId("doc-1")))
        notices.clear()
        assertFalse("after Reset all settings", notices.wasShown(DocumentId("doc-1")))
        assertFalse(OfficeNotices(file).wasShown(DocumentId("doc-2")))
        notices.markShown(DocumentId("doc-1"))
        assertTrue(OfficeNotices(file).wasShown(DocumentId("doc-1")))
        OfficeNotices(File(tmp.root, "none.kv")).clear() // nothing to forget: no file is made, nothing fails
        assertFalse(File(tmp.root, "none.kv").exists())
    }
}
