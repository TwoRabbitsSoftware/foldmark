// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.FileNotFoundException

/** What a kept warning says about a failure: the whole exception in debug and phoneTest, only its class name in release (rq-b230564b8af5's NIT-2). */
class FailureLogTest {
    private val picked = FileNotFoundException("content://com.example.documents/document/primary%3ADocuments%2FŠabac%20plan.pdf: open failed")

    @After fun back() {
        FailureLog.whole = false
    }

    @Test fun `the default says the class name only, never the exception's message`() {
        assertFalse("off until the app turns it on", FailureLog.whole)
        assertEquals("Home's list could not be read (FileNotFoundException)", FailureLog.text("Home's list could not be read", picked))
        assertNull("no exception goes to the log, so no message and no stack", FailureLog.detail(picked))
        assertEquals("FileNotFoundException", FailureLog.brief(picked))
        assertFalse(FailureLog.text("x", picked).contains("content://"))
    }

    @Test fun `with the whole exception on, the text is the warning's own and the exception goes with it`() {
        FailureLog.whole = true
        assertEquals("Home's list could not be read", FailureLog.text("Home's list could not be read", picked))
        assertSame(picked, FailureLog.detail(picked))
        assertEquals(picked.toString(), FailureLog.brief(picked))
    }

    @Test fun `a warning without an exception is its text alone`() {
        assertEquals("Ink could not be saved", FailureLog.text("Ink could not be saved", null))
        assertNull(FailureLog.detail(null))
    }
}
