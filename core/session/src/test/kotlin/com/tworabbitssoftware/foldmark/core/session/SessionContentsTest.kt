// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.engine.api.OutlineEntry
import com.tworabbitssoftware.foldmark.engine.api.OutlineList
import com.tworabbitssoftware.foldmark.engine.api.PageLink
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-6 M2c: the session's contents and links. Empty is empty (never null, never a failure), and an engine that does not know them has none. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionContentsTest {
    private fun TestScope.session(engine: FakeEngine) = DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10)

    @Test fun `a document with no outline has an empty contents list`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        assertEquals(emptyList<OutlineEntry>(), s.outline().entries)
        s.close()
    }

    @Test fun `the outline is what the engine reads`() = runTest {
        val engine = FakeEngine()
        engine.outlineToReturn = OutlineList(listOf(OutlineEntry("Part A", 0, listOf(OutlineEntry("Chapter 1", 3)))), truncated = true)
        val s = session(engine)
        s.open(noFile, null)
        val outline = s.outline()
        assertEquals("Chapter 1", outline.entries.single().children.single().title)
        assertTrue("a list that was cut short says so", outline.truncated)
        s.close()
    }

    @Test fun `an engine that cannot read contents has none, and that is not a failure`() = runTest {
        val engine = FakeEngine()
        engine.outlineToReturn = null
        val s = session(engine)
        s.open(noFile, null)
        assertEquals(emptyList<OutlineEntry>(), s.outline().entries)
        assertTrue(!s.outline().truncated)
        s.close()
    }

    @Test fun `a page with no links has an empty list, and so has one an engine cannot read`() = runTest {
        val engine = FakeEngine()
        engine.linksByPage[2] = null // throws NotImplementedYet
        val s = session(engine)
        s.open(noFile, null)
        assertEquals(emptyList<PageLink>(), s.links(0))
        assertEquals(emptyList<PageLink>(), s.links(2))
        s.close()
    }

    @Test fun `links are remembered per page, so a second tap needs no engine call`() = runTest {
        val engine = FakeEngine()
        engine.linksByPage[1] = listOf(PageLink(0f, 0f, 10f, 10f, LinkTarget.Address("https://example.org")))
        val s = session(engine)
        s.open(noFile, null)
        assertEquals(1, s.links(1).size)
        assertEquals(1, s.links(1).size)
        assertEquals(1, engine.linkCalls)
        s.close()
    }

    @Test fun `after a reload the links are read again for the new handle`() = runTest {
        val engine = FakeEngine()
        engine.linksByPage[0] = listOf(PageLink(0f, 0f, 10f, 10f, LinkTarget.InDocument(1)))
        val s = session(engine)
        s.open(noFile, null)
        s.links(0)
        s.close()
        s.open(noFile, null)
        assertTrue(s.links(0).isNotEmpty())
        assertEquals("one read per opening", 2, engine.linkCalls)
        s.close()
    }

    @Test fun `a link's destination is found again by the engine, and null when it cannot be found`() = runTest {
        val engine = FakeEngine()
        engine.destinationPages["ch3.xhtml#target"] = 52
        val s = session(engine)
        s.open(noFile, null)
        assertEquals(52, s.resolveLink("ch3.xhtml#target"))
        assertEquals(null, s.resolveLink("gone.xhtml#nowhere"))
        s.close()
    }
}
