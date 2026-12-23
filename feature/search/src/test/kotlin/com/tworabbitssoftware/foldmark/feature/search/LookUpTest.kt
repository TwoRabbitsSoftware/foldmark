// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of F-35 that need no Android: when the Look up row is unavailable and why, the length limit, what SH-13 writes for a row, and that Foldmark is never offered itself. */
class LookUpTest {
    @Test fun `a row that can be used has no reason`() {
        assertNull(LookUp.why(copyAllowed = true, appCount = 1, chars = 6))
    }

    @Test fun `until Foldmark has read what the file allows the row is unavailable and says nothing`() {
        assertEquals(LookUp.Why.Unknown, LookUp.why(copyAllowed = null, appCount = 3, chars = 6))
    }

    @Test fun `the author's restriction is the same rule as Copy and comes first`() {
        assertEquals(LookUp.Why.Restricted, LookUp.why(copyAllowed = false, appCount = 3, chars = 6))
        assertEquals("even with no app and too much text", LookUp.Why.Restricted, LookUp.why(copyAllowed = false, appCount = 0, chars = 9_999))
    }

    @Test fun `no app that takes text makes the row unavailable`() {
        assertEquals(LookUp.Why.NoApp, LookUp.why(copyAllowed = true, appCount = 0, chars = 6))
    }

    @Test fun `5000 characters are allowed and 5001 are not`() {
        assertEquals(5_000, LookUp.MAX_CHARS)
        assertNull(LookUp.why(copyAllowed = true, appCount = 1, chars = 5_000))
        assertEquals(LookUp.Why.TooLong, LookUp.why(copyAllowed = true, appCount = 1, chars = 5_001))
    }

    @Test fun `only an activity that Foldmark can start is listed`() {
        assertTrue("exported, no guard", LookUp.startable(exported = true, permission = null) { false })
        assertTrue("an empty guard is none", LookUp.startable(exported = true, permission = "") { false })
        assertTrue("a guard Foldmark holds", LookUp.startable(exported = true, permission = "p.HELD") { it == "p.HELD" })
        assertFalse("a guard Foldmark does not hold", LookUp.startable(exported = true, permission = "p.OTHER") { it == "p.HELD" })
        assertFalse("not exported", LookUp.startable(exported = false, permission = null) { true })
    }

    @Test fun `a row names the app under the action only when it is another name`() {
        assertTrue(LookUp.showsAppName("Translate", "Cuprija Dictionary"))
        assertFalse(LookUp.showsAppName("Cuprija Dictionary", "Cuprija Dictionary"))
        assertFalse("no app name to show", LookUp.showsAppName("Translate", ""))
        assertEquals("Translate, Cuprija Dictionary", LookUp.spokenRow("Translate", "Cuprija Dictionary"))
        assertEquals("Cuprija Dictionary", LookUp.spokenRow("Cuprija Dictionary", "Cuprija Dictionary"))
    }

    @Test fun `Foldmark itself is never in the list and the order of the others is kept`() {
        val all = listOf("com.example.sabac" to "Sabac", "com.tworabbitssoftware.foldmark" to "Foldmark", "com.example.zabalj" to "Zabalj", "com.tworabbitssoftware.foldmark" to "Foldmark again")
        assertEquals(listOf("Sabac", "Zabalj"), LookUp.withoutOwn(all, "com.tworabbitssoftware.foldmark") { it.first }.map { it.second })
        // the debug build has its own id: its own words are not offered back either
        assertEquals(listOf("Sabac"), LookUp.withoutOwn(listOf("com.example.sabac" to "Sabac", "com.tworabbitssoftware.foldmark.debug" to "Debug"), "com.tworabbitssoftware.foldmark.debug") { it.first }.map { it.second })
    }
}
