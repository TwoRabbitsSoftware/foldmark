// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The name a copy is given in Downloads (F-71, cycle keep-a-copy): every file system takes it. Sample text is place names. */
class DownloadsStoreTest {
    @Test fun `a plain name stays as it is`() {
        assertEquals("Cacak Cuprija.pdf", DownloadsStore.cleanName("Cacak Cuprija.pdf", "the file.pdf"))
    }

    @Test fun `path marks and the characters a file system refuses become underscores`() {
        assertEquals("Sabac_Zabalj_ Zrenjanin_.pdf", DownloadsStore.cleanName("Sabac/Zabalj\\ Zrenjanin?.pdf", "x.pdf"))
        assertEquals("a_b_c_d_e_f_g_h.pdf", DownloadsStore.cleanName("a:b*c?d\"e<f>g|h.pdf", "x.pdf"))
    }

    @Test fun `a blank name, or only dots, is the fallback`() {
        assertEquals("the file.pdf", DownloadsStore.cleanName("   ", "the file.pdf"))
        assertEquals("the file.pdf", DownloadsStore.cleanName("...", "the file.pdf"))
        assertEquals("the file.pdf", DownloadsStore.cleanName("", "the file.pdf"))
    }

    @Test fun `a name does not begin with a dot (a hidden file) and control letters go`() {
        assertEquals("secret.pdf", DownloadsStore.cleanName(".secret.pdf", "x.pdf"))
        assertEquals("a_b.pdf", DownloadsStore.cleanName("a\nb.pdf", "x.pdf"))
    }

    @Test fun `a very long name is cut and keeps its ending`() {
        val cleaned = DownloadsStore.cleanName("Zrenjanin ".repeat(40) + ".docx", "x.pdf")
        assertTrue("at most 120 letters, got ${cleaned.length}", cleaned.length <= 120)
        assertTrue(cleaned.endsWith(".docx"))
    }
}
