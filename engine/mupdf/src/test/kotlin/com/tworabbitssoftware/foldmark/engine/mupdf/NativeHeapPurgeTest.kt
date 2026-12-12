// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** tk-ae236818f2aa: the allocator purge is an optimisation, never a crash; and the resident memory it logs is read right. */
class NativeHeapPurgeTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aLoadedLibraryIsLoadedOnceAndItsAnswerReturned() {
        var loads = 0
        var calls = 0
        val call = OptionalNativeCall("x", load = { loads++ }, call = { calls++; 1 })
        assertEquals(1, call.run())
        assertEquals(1, call.run())
        assertEquals("loaded once", 1, loads)
        assertEquals(2, calls)
    }

    @Test fun aLibraryThatDoesNotLoadTurnsTheCallOffWithoutThrowing() {
        var loads = 0
        var calls = 0
        val call = OptionalNativeCall("x", load = { loads++; throw UnsatisfiedLinkError("dlopen failed: library \"libx.so\" not found") }, call = { calls++; 1 })
        assertNull(call.run())
        assertNull(call.run())
        assertEquals("not tried again", 1, loads)
        assertEquals("never called", 0, calls)
    }

    @Test fun aLoadThatIsRefusedTurnsTheCallOffWithoutThrowing() {
        val call = OptionalNativeCall("x", load = { throw SecurityException("no") }, call = { 1 })
        assertNull(call.run())
    }

    @Test fun aFunctionMissingFromTheLibraryTurnsTheCallOffWithoutThrowing() {
        var calls = 0
        val call = OptionalNativeCall("x", load = {}, call = { calls++; throw UnsatisfiedLinkError("No implementation found") })
        assertNull(call.run())
        assertNull(call.run())
        assertEquals("not called again", 1, calls)
    }

    /** On the JVM (no Android, no library) the real object answers null and throws nothing: what a phone without the library gets. */
    @Test fun theRealPurgeWithoutItsLibraryAnswersNull() {
        assertNull(NativeHeapPurge.run())
    }

    @Test fun theResidentAnonymousMemoryIsReadFromTheStatusFile() {
        val status = folder.newFile("status").apply {
            writeText("Name:\tfoldmark:engine\nVmRSS:\t  198432 kB\nRssAnon:\t  151204 kB\nRssFile:\t   47228 kB\n")
        }
        assertEquals(151204L, NativeHeapPurge.residentAnonymousKb(status))
    }

    @Test fun aStatusFileWithoutTheLineOrMissingGivesNull() {
        assertNull(NativeHeapPurge.residentAnonymousKb(folder.newFile("empty")))
        assertNull(NativeHeapPurge.residentAnonymousKb(folder.root.resolve("absent")))
    }
}
