// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The one-time notices of a form (F-50, cycle 70): remembered per document, per kind, bounded to the newest 500, and emptied by "Reset all settings". Place names only. */
class FormNoticesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file() = File(tmp.root, "form-notices.kv")

    @Test fun `a notice is remembered per document and per kind and survives a restart`() {
        val a = FormNotices(file())
        assertFalse(a.wasShown(DocumentId("doc-sabac"), FormNoticeKind.Hybrid))
        a.markShown(DocumentId("doc-sabac"), FormNoticeKind.Hybrid)
        assertTrue(a.wasShown(DocumentId("doc-sabac"), FormNoticeKind.Hybrid))
        assertFalse("the other kind is its own", a.wasShown(DocumentId("doc-sabac"), FormNoticeKind.Scripts))
        assertFalse("another document is its own", a.wasShown(DocumentId("doc-cacak"), FormNoticeKind.Hybrid))
        assertTrue("a new object over the same file (a restart)", FormNotices(file()).wasShown(DocumentId("doc-sabac"), FormNoticeKind.Hybrid))
    }

    @Test fun `both kinds of one document take one entry and a repeat changes nothing`() {
        val n = FormNotices(file())
        n.markShown(DocumentId("doc-zabalj"), FormNoticeKind.Hybrid)
        n.markShown(DocumentId("doc-zabalj"), FormNoticeKind.Scripts)
        n.markShown(DocumentId("doc-zabalj"), FormNoticeKind.Scripts)
        assertTrue(n.wasShown(DocumentId("doc-zabalj"), FormNoticeKind.Hybrid))
        assertTrue(n.wasShown(DocumentId("doc-zabalj"), FormNoticeKind.Scripts))
        assertEquals("one document, one entry", 1, file().readLines().count { it.matches(Regex("[0-9]+=.*")) })
    }

    @Test fun `a damaged file says never shown, and the newest 500 documents are the ones remembered`() {
        file().writeText("not our file\n")
        val n = FormNotices(file())
        assertFalse(n.wasShown(DocumentId("doc-1"), FormNoticeKind.Scripts))
        for (i in 0 until FormNotices.LIMIT + 5) n.markShown(DocumentId("doc-$i"), FormNoticeKind.Scripts)
        assertFalse("the oldest went", n.wasShown(DocumentId("doc-0"), FormNoticeKind.Scripts))
        assertTrue(n.wasShown(DocumentId("doc-${FormNotices.LIMIT + 4}"), FormNoticeKind.Scripts))
    }

    @Test fun `Reset all settings clears them and a notice is remembered again after`() {
        val n = FormNotices(file())
        n.markShown(DocumentId("doc-1"), FormNoticeKind.Hybrid)
        n.markShown(DocumentId("doc-2"), FormNoticeKind.Scripts)
        n.clear()
        assertFalse(n.wasShown(DocumentId("doc-1"), FormNoticeKind.Hybrid))
        assertFalse(FormNotices(file()).wasShown(DocumentId("doc-2"), FormNoticeKind.Scripts))
        n.markShown(DocumentId("doc-1"), FormNoticeKind.Hybrid)
        assertTrue(FormNotices(file()).wasShown(DocumentId("doc-1"), FormNoticeKind.Hybrid))
        FormNotices(File(tmp.root, "none.kv")).clear() // nothing to forget: no file is made
        assertFalse(File(tmp.root, "none.kv").exists())
    }
}
