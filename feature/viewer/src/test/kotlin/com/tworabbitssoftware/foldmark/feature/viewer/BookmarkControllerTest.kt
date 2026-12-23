// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.Bookmark
import com.tworabbitssoftware.foldmark.core.model.BookmarkAdd
import com.tworabbitssoftware.foldmark.core.model.BookmarkList
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.core.model.BookmarkTotals
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** F-21: what the controller says after a change. A change that failed or was refused is [BookmarkNote.visible] (it is drawn, not only spoken); an add and a remove are not (they show themselves). */
@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkControllerTest {
    /** A store in memory whose [add] can throw or say Full. */
    private class FakeStore(var addThrows: Boolean = false, var addResult: BookmarkAdd = BookmarkAdd.Added) : BookmarkStore {
        val pages = sortedSetOf<Int>()
        override fun list(id: DocumentId) = BookmarkList(pages.map { Bookmark(it, null, 10) })
        override fun add(id: DocumentId, page: Int, pageCount: Int): BookmarkAdd {
            if (addThrows) throw IOException("the phone is full")
            if (addResult == BookmarkAdd.Added) pages += page
            return addResult
        }
        override fun remove(id: DocumentId, page: Int) = pages.remove(page)
        override fun rename(id: DocumentId, page: Int, name: String) = page in pages
        override fun copy(from: DocumentId, to: DocumentId) = Unit
        override fun handOver(from: DocumentId, to: DocumentId) = Unit
        override fun forget(id: DocumentId) = Unit
        override fun totals() = BookmarkTotals(pages.size, if (pages.isEmpty()) 0 else 1)
        override fun deleteAll() = pages.clear()
    }

    private val id = DocumentId("doc-test")

    @Test fun `a write that throws is a visible failure and the list stays as it was`() = runTest {
        val store = FakeStore(addThrows = true)
        val controller = BookmarkController(store, id, this, UnconfinedTestDispatcher(testScheduler))
        controller.toggle(3, 10)
        advanceUntilIdle()
        val note = controller.note
        assertNotNull(note)
        assertEquals(BookmarkNote.Kind.Failed, note!!.kind)
        assertTrue("it is drawn, not only spoken", note.visible)
        assertTrue(controller.list.bookmarks.isEmpty())
    }

    @Test fun `a file that is full says so visibly when another page is bookmarked`() = runTest {
        val store = FakeStore(addResult = BookmarkAdd.Full)
        val controller = BookmarkController(store, id, this, UnconfinedTestDispatcher(testScheduler))
        controller.toggle(3, 10)
        advanceUntilIdle()
        assertEquals(BookmarkNote.Kind.Full, controller.note!!.kind)
        assertTrue(controller.note!!.visible)
    }

    @Test fun `a failure notice is claimed once, so a layout that starts anew does not show it again`() = runTest {
        val store = FakeStore(addThrows = true)
        val controller = BookmarkController(store, id, this, UnconfinedTestDispatcher(testScheduler))
        controller.toggle(3, 10)
        advanceUntilIdle()
        val first = controller.note!!
        assertTrue("the first time it is shown", controller.claimShown(first.serial))
        assertFalse("the same note again (the fold changed the layout): not shown", controller.claimShown(first.serial))
        controller.toggle(4, 10)
        advanceUntilIdle()
        val second = controller.note!!
        assertTrue("a newer failure is a new note", second.serial > first.serial)
        assertTrue(controller.claimShown(second.serial))
        assertFalse("and an older one is never shown after it", controller.claimShown(first.serial))
    }

    @Test fun `an add and a remove are announced but not drawn, and a restored sheet waits for the first read`() = runTest {
        val store = FakeStore()
        val controller = BookmarkController(store, id, this, UnconfinedTestDispatcher(testScheduler))
        assertFalse("nothing has been read yet", controller.loaded)
        assertNull(controller.note)
        controller.toggle(3, 10)
        advanceUntilIdle()
        assertEquals(BookmarkNote.Kind.Added, controller.note!!.kind)
        assertFalse(controller.note!!.visible)
        assertTrue(controller.loaded)
        controller.toggle(3, 10)
        advanceUntilIdle()
        assertEquals(BookmarkNote.Kind.Removed, controller.note!!.kind)
        assertFalse(controller.note!!.visible)
    }
}
