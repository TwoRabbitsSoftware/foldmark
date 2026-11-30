// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.ui.text.font.FontWeight
import com.tworabbitssoftware.foldmark.engine.api.LinkKind
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.engine.api.OutlineEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-6 M2c: the logic of SH-01 (which rows show, which entry is "You are here", sheet or panel) and of a tap on a link (F-15, D-06). */
class ContentsAndLinksTest {
    private val tree = listOf(
        OutlineEntry("1. Parties", 0),
        OutlineEntry("4. Rent", 3, listOf(OutlineEntry("Deposit", 3, listOf(OutlineEntry("Amount", 4))), OutlineEntry("Late fee", 5))),
        OutlineEntry("Signatures", 11),
    )

    // ---- the rows

    @Test fun `every entry shows while nothing is folded, with its depth and path`() {
        val rows = ContentsLogic.rows(tree, emptySet())
        assertEquals(listOf("1. Parties", "4. Rent", "Deposit", "Amount", "Late fee", "Signatures"), rows.map { it.entry.title })
        assertEquals(listOf(0, 0, 1, 2, 1, 0), rows.map { it.depth })
        assertEquals(listOf("0", "1", "1/0", "1/0/0", "1/1", "2"), rows.map { it.path })
    }

    @Test fun `a folded entry hides everything below it and says it is folded`() {
        val rows = ContentsLogic.rows(tree, setOf("1"))
        assertEquals(listOf("1. Parties", "4. Rent", "Signatures"), rows.map { it.entry.title })
        val rent = rows.first { it.path == "1" }
        assertTrue(rent.hasChildren)
        assertFalse(rent.expanded)
    }

    @Test fun `folding an inner entry hides only what is below it`() {
        assertEquals(listOf("1. Parties", "4. Rent", "Deposit", "Late fee", "Signatures"), ContentsLogic.rows(tree, setOf("1/0")).map { it.entry.title })
    }

    @Test fun `null or empty contents have no rows`() {
        assertEquals(0, ContentsLogic.rows(null, emptySet()).size)
        assertEquals(0, ContentsLogic.rows(emptyList(), emptySet()).size)
    }

    // ---- "You are here"

    @Test fun `the entry the reader is in is the last one at or before the page`() {
        assertEquals("0", ContentsLogic.currentPath(tree, 0))
        assertEquals("0", ContentsLogic.currentPath(tree, 2))
        assertEquals("1/0", ContentsLogic.currentPath(tree, 3)) // Rent and Deposit both start on page 4: the deeper one comes last
        assertEquals("1/0/0", ContentsLogic.currentPath(tree, 4))
        assertEquals("1/1", ContentsLogic.currentPath(tree, 8))
        assertEquals("2", ContentsLogic.currentPath(tree, 11))
    }

    @Test fun `above the first entry, or with no entry that has a page, nothing is marked`() {
        assertNull(ContentsLogic.currentPath(listOf(OutlineEntry("Later", 5)), 2))
        assertNull(ContentsLogic.currentPath(listOf(OutlineEntry("Nowhere", null)), 2))
        assertNull(ContentsLogic.currentPath(null, 2))
        assertNull(ContentsLogic.currentPath(emptyList(), 2))
    }

    @Test fun `the ancestors of a path are the entries that must be open`() {
        assertEquals(listOf("1", "1/0"), ContentsLogic.ancestors("1/0/0"))
        assertEquals(emptyList<String>(), ContentsLogic.ancestors("2"))
    }

    // ---- sheet or side panel

    @Test fun `a window that is wide and tall enough gets a side panel, anything else a sheet`() {
        assertTrue("the open pdf-fold, 852 x 883", ContentsLayout.isSidePanel(852, 883))
        assertTrue("Medium: a tablet in portrait", ContentsLayout.isSidePanel(700, 900))
        assertFalse("a phone in portrait, 411 x 900", ContentsLayout.isSidePanel(411, 900))
        assertFalse("a phone in landscape, 923 x 411: compact height, so a sheet", ContentsLayout.isSidePanel(923, 411))
        assertFalse("just under Medium", ContentsLayout.isSidePanel(599, 900))
        assertFalse("just under the height line", ContentsLayout.isSidePanel(900, 479))
        assertTrue("on both lines", ContentsLayout.isSidePanel(600, 480))
    }

    // ---- what a tap on a link does

    private fun decide(target: LinkTarget, ask: Boolean = true, pages: Int = 60) = LinkDecisions.of(target, pages, ask)

    @Test fun `an internal link jumps`() {
        assertEquals(LinkDecision.Jump(39), decide(LinkTarget.InDocument(39)))
        assertEquals("the link's own destination goes with the jump", LinkDecision.Jump(39, "ch3.xhtml#target"), decide(LinkTarget.InDocument(39, "ch3.xhtml#target")))
    }

    @Test fun `an internal link to a page the document does not have does nothing`() {
        assertEquals(LinkDecision.None, decide(LinkTarget.InDocument(60)))
        assertEquals(LinkDecision.None, decide(LinkTarget.InDocument(-1)))
    }

    @Test fun `a web link asks first, with the full address, while the setting is on`() {
        val d = decide(LinkTarget.Address("https://www.example.com/tenant-portal/terms"))
        assertEquals(LinkDecision.Ask("https://www.example.com/tenant-portal/terms", LinkKind.Web), d)
    }

    @Test fun `a web link opens at once only when the setting is off, mail and phone always ask`() {
        assertEquals(LinkDecision.OpenNow("https://example.org"), decide(LinkTarget.Address("https://example.org"), ask = false))
        assertEquals(LinkDecision.Ask("mailto:a@b.example", LinkKind.Mail), decide(LinkTarget.Address("mailto:a@b.example"), ask = false))
        assertEquals(LinkDecision.Ask("tel:+38132000000", LinkKind.Phone), decide(LinkTarget.Address("tel:+38132000000"), ask = false))
    }

    @Test fun `any other type is unsupported, whatever the setting`() {
        for (uri in listOf("file:///sdcard/x.pdf", "javascript:alert(1)", "launch:cmd", "", "   ", "no scheme")) {
            assertEquals(uri, LinkDecision.Unsupported, decide(LinkTarget.Address(uri)))
            assertEquals(uri, LinkDecision.Unsupported, decide(LinkTarget.Address(uri), ask = false))
        }
    }

    @Test fun `the address is shown whole, only trimmed`() {
        assertEquals(LinkDecision.Ask("https://example.org/a b?x=1#top", LinkKind.Web), decide(LinkTarget.Address("  https://example.org/a b?x=1#top ")))
    }

    // ---- the address as shown

    @Test fun `a web address has its host in bold and keeps every character`() {
        val text = addressText("https://www.example.com/tenant-portal/terms", LinkKind.Web)
        assertEquals("https://www.example.com/tenant-portal/terms", text.text)
        val bold = text.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertEquals(1, bold.size)
        assertEquals("www.example.com", text.text.substring(bold[0].start, bold[0].end))
    }

    @Test fun `the host ends at a query or a fragment too`() {
        val text = addressText("http://example.org?x=1", LinkKind.Web)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("example.org", text.text.substring(bold.start, bold.end))
    }

    @Test fun `a mail or phone address is plain`() {
        assertEquals(0, addressText("mailto:lease@example.org", LinkKind.Mail).spanStyles.size)
        assertEquals("tel:+38132000000", addressText("tel:+38132000000", LinkKind.Phone).text)
    }

    // ---- the address as it is read (WO-6 round 2, MIN-1)

    @Test fun `only the host is bold, and the user info before it is plain`() {
        val text = addressText("https://bank.example@evil.example/login", LinkKind.Web)
        assertEquals("https://bank.example@evil.example/login", text.text)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("evil.example", text.text.substring(bold.start, bold.end))
    }

    @Test fun `a host outside ASCII is shown as punycode and that is what is bold`() {
        val text = addressText("https://bánk.example/", LinkKind.Web)
        assertEquals("https://xn--bnk-ela.example/", text.text)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("xn--bnk-ela.example", text.text.substring(bold.start, bold.end))
    }

    @Test fun `a tap on a link with a bidi control or an invisible character shows the unsupported note and asks nothing`() {
        for (uri in listOf("https://example.org/‮gpj.exe", "https://exa​mple.org/", "mailto:a⁦b@example.org")) {
            assertEquals(uri, LinkDecision.Unsupported, LinkDecisions.of(LinkTarget.Address(uri), 10, askBeforeOpeningWebLinks = true))
        }
    }
}
