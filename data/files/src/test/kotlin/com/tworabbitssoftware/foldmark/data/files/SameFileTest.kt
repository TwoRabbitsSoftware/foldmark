// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

/** [isSameFile]: when Save a copy must refuse the place the person picked. */
class SameFileTest {
    private val own = "content://downloads/own"
    private val picked = "content://picker/other"

    /** Files by address: a name and their bytes, or null bytes for a file that is described but cannot be read. */
    private class Files(private val names: Map<String, String>, private val bytes: Map<String, String?>) : TargetIo {
        override fun meta(address: String) = names[address]?.let { TargetMeta(sizeBytes = bytes[address]?.length?.toLong() ?: 4L, modifiedMillis = null, supportsWrite = true, displayName = it) }
        override fun openRead(address: String): InputStream = bytes[address]?.byteInputStream() ?: throw IOException("cannot be read")
        override fun openWrite(address: String, mode: String): WriteSink = throw IOException("the question never writes")
    }

    private fun files(pickedName: String, pickedBytes: String?) = Files(mapOf(own to "Šabac.pdf", picked to pickedName), mapOf(own to "abcd", picked to pickedBytes))

    @Test fun aFileWithTheSameNameAndSizeThatCannotBeReadIsRefused() {
        assertTrue(files("Šabac.pdf", null).isSameFile(picked, own))
    }

    @Test fun theSameNameAndBytesUnderAnotherAddressIsRefused() {
        assertTrue(files("Šabac.pdf", "abcd").isSameFile(picked, own))
    }

    @Test fun otherBytesOrAnotherNameAreAnotherFile() {
        assertFalse(files("Šabac.pdf", "wxyz").isSameFile(picked, own))
        assertFalse(files("Žabalj.pdf", null).isSameFile(picked, own))
    }

    @Test fun theSameAddressIsTheSameFileWithoutReadingIt() {
        assertTrue(Files(emptyMap(), emptyMap()).isSameFile(own, own))
    }
}
