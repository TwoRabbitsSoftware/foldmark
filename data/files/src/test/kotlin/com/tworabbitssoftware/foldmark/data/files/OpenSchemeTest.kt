// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSchemeTest {
    @Test fun `only content addresses are opened`() {
        assertTrue(isAllowedOpenScheme("content"))
    }

    @Test fun `file addresses and every other scheme are refused`() {
        for (scheme in listOf("file", "http", "https", "ftp", "android.resource", "intent", "javascript", "data", "Content", "", null)) {
            assertFalse("$scheme", isAllowedOpenScheme(scheme))
        }
    }
}
