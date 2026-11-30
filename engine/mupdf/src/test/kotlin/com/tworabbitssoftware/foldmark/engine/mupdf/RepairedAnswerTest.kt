// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RepairedAnswerTest {
    @Test fun `a reply that says repaired or not repaired is believed`() {
        assertTrue(repairedFrom(hasKey = true, value = true))
        assertFalse(repairedFrom(hasKey = true, value = false))
    }

    @Test fun `a reply without the answer is an error, never not repaired`() {
        assertThrows(IllegalArgumentException::class.java) { repairedFrom(hasKey = false, value = false) }
        assertThrows(IllegalArgumentException::class.java) { repairedFrom(hasKey = false, value = true) }
    }
}
