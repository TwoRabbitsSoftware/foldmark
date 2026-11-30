// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** F-43 (10 Settings, 09 Privacy): the author name is blank by default, and blank writes nothing. Place names only. */
class AuthorNameTest {
    @Test fun `blank in, nothing to write out, for empty, spaces, line breaks, tabs and no text at all`() {
        assertNull(AuthorName.toWrite(null))
        assertNull(AuthorName.toWrite(""))
        assertNull(AuthorName.toWrite("   "))
        assertNull(AuthorName.toWrite("\n\t \r\n"))
        assertEquals("", AuthorName.clean(null))
    }

    @Test fun `a name is kept as typed, with our letters, and written as it is`() {
        assertEquals("Šabac Studio", AuthorName.toWrite("Šabac Studio"))
        assertEquals("Čačak Ćuprija Đurđevdan Šabac Žabalj", AuthorName.toWrite("Čačak Ćuprija Đurđevdan Šabac Žabalj"))
        assertEquals("Ниш", AuthorName.toWrite("Ниш"))
    }

    @Test fun `the ends are trimmed and a line break or a tab becomes one space`() {
        assertEquals("Šabac Studio", AuthorName.toWrite("  Šabac Studio \n"))
        assertEquals("Šabac Studio", AuthorName.toWrite("Šabac\n\tStudio"))
    }

    @Test fun `a long name is cut to 100 characters, never in the middle of a pair, and the cut leaves no space at the end`() {
        val long = "a".repeat(150)
        assertEquals(100, AuthorName.clean(long).length)
        val pairs = "😀".repeat(120) // 120 characters outside the basic plane
        val cut = AuthorName.clean(pairs)
        assertEquals(100, cut.codePointCount(0, cut.length))
        assertEquals("a".repeat(99), AuthorName.clean("a".repeat(99) + " " + "b".repeat(10)))
    }
}
