// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The title a recovered entry is named by (SH-11): read from the file's own bytes, the last one wins, anything else is null. */
class PdfTitleTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun pdf(body: String): File = File(tmp.root, "x.pdf").also { it.writeBytes(("%PDF-1.7\n" + body + "\n%%EOF\n").toByteArray(Charsets.ISO_8859_1)) }

    @Test fun anAsciiLiteralTitleIsRead() {
        assertEquals("Supplier contract", PdfTitle.read(pdf("1 0 obj\n<< /Title (Supplier contract) /Producer (x) >>\nendobj")))
    }

    @Test fun aLiteralTitleWithEscapedParenthesesAndBackslashIsRead() {
        assertEquals("""Supplier (final) \ draft""", PdfTitle.read(pdf("""<< /Title (Supplier \(final\) \\ draft) >>""")))
    }

    @Test fun aLiteralTitleInUtf16WithTheByteOrderMarkIsRead() {
        // the bytes FE FF 01 60 00 61 00 62 00 61 00 63 written as an octal-escaped literal: "Šabac"
        assertEquals("Šabac", PdfTitle.read(pdf("""<< /Title (\376\377\001\140\000a\000b\000a\000c) >>""")))
    }

    @Test fun aHexTitleInUtf16IsRead() {
        assertEquals("Šabac", PdfTitle.read(pdf("<< /Title <FEFF01600061006200610063> >>")))
    }

    @Test fun theLastTitleWinsBecauseAnIncrementalSaveAddsANewerOne() {
        assertEquals("Newer", PdfTitle.read(pdf("<< /Title (Older) >>\nendobj\n<< /Title (Newer) >>")))
    }

    @Test fun noTitleOrABlankOneIsNull() {
        assertNull(PdfTitle.read(pdf("<< /Producer (x) >>")))
        assertNull(PdfTitle.read(pdf("<< /Title (   ) >>")))
        assertNull(PdfTitle.read(File(tmp.root, "missing.pdf")))
    }
}
