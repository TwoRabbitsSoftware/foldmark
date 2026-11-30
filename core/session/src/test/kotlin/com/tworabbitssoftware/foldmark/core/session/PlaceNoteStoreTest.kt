// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Place
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PlaceNoteStoreTest {
    private lateinit var dir: File
    private lateinit var store: PlaceNoteStore

    @Before fun setUp() {
        dir = java.nio.file.Files.createTempDirectory("place").toFile()
        store = PlaceNoteStore(dir)
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    @Test fun `a saved place is read back exactly`() {
        val id = DocumentId("abc")
        val p = Place(page = 36, centerX = 0.125f, centerY = 0.875f, zoom = 2.5f)
        store.save(id, p)
        assertEquals(p, store.load(id))
    }

    @Test fun `no note means null`() {
        assertNull(store.load(DocumentId("never-saved")))
    }

    @Test fun `a damaged note is no note and never throws`() {
        val id = DocumentId("damaged")
        for (text in listOf("", "foldmark-place 1\n", "garbage\n1 2 3 4\n", "foldmark-place 1\nx y z w\n", "foldmark-place 1\n1 2 3\n")) {
            store.fileFor(id).writeText(text)
            assertNull("for: $text", store.load(id))
        }
    }

    @Test fun `out of range numbers in a note are brought back into range`() {
        val id = DocumentId("range")
        store.fileFor(id).writeText("foldmark-place 1\n-4 9.0 -3.0 0.0\n")
        assertEquals(Place(0, 1f, 0f, 1f), store.load(id))
    }

    @Test fun `an id with unsafe characters still gives a safe file name inside the folder`() {
        val id = DocumentId("../../etc/passwd content://x?y=z")
        store.save(id, Place.START)
        assertEquals(Place.START, store.load(id))
        assertTrue(store.fileFor(id).parentFile == dir)
        assertTrue(dir.listFiles()!!.all { it.name.matches(Regex("[A-Za-z0-9_\\-.]+")) })
    }

    @Test fun `the newest note wins`() {
        val id = DocumentId("twice")
        store.save(id, Place(1, 0.5f, 0.5f, 1f))
        store.save(id, Place(2, 0.5f, 0.5f, 1f))
        assertEquals(2, store.load(id)?.page)
    }

    @Test fun `delete removes the note`() {
        val id = DocumentId("gone")
        store.save(id, Place.START)
        store.delete(id)
        assertNull(store.load(id))
    }
}
