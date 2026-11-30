// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.api

/**
 * One entry of the document's contents (its outline, F-14). **Added in WO-6 (m2c-contents-links), outside the frozen types, with the lead's approval:** additions only.
 *
 * @property title what the document calls the entry; never null (an entry the file gave no title shows as an empty string, and the screen names it by its page).
 * @property page the page the entry goes to, counted from 0; null when the entry goes nowhere inside the document (an address, or a place the engine cannot find).
 * @property children the entries below it, in order; empty for a leaf.
 */
data class OutlineEntry(val title: String, val page: Int?, val children: List<OutlineEntry> = emptyList())

/**
 * The contents of a document as the engine sends them: the [entries] and whether the list was **cut short** ([truncated]): a document can have more outline than fits
 * through the process boundary in one reply (a byte budget, see the engine), and then the screen says so instead of showing a list that looks whole.
 */
class OutlineList(val entries: List<OutlineEntry>, val truncated: Boolean = false) {
    companion object {
        val EMPTY = OutlineList(emptyList())
    }
}

/** Where a link on a page goes (F-15). */
sealed interface LinkTarget {
    /**
     * An internal link: another place in this document. [page] counts from 0, **in the layout the document is in when the link is read**. [destination] is where the link goes as the file wrote it
     * (for an EPUB, MuPDF's `chapter.xhtml#anchor`; for a PDF, `#page=12`), or null when the engine did not keep it: a flowing document's re-layout moves every page, and [PdfEngine.resolveLink] finds the
     * destination's page again in the new layout (F-98, cycle 66).
     */
    data class InDocument(val page: Int, val destination: String? = null) : LinkTarget

    /**
     * A link to an address outside the document, exactly as the file wrote it (`https://...`, `mailto:...`, `tel:...`, or something the app never opens). The
     * app decides what to do with it ([LinkKind]); **the engine never opens anything**.
     */
    data class Address(val uri: String) : LinkTarget
}

/**
 * One link on a page: the rectangle it covers, in PDF points from the page's top-left corner as shown (the same space as [TextRange] quads), and where it goes.
 */
data class PageLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val target: LinkTarget) {
    /** True if the point ([x], [y], in the same space) is inside the rectangle. */
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/**
 * What a link address is, for F-15: web, mail and phone links are offered to another app after the user confirms (D-06); **every other type is ignored** with
 * "This link type is not supported for your safety" (a file, a launch action, a form submission, a script, a custom scheme).
 */
enum class LinkKind { Web, Mail, Phone, Unsupported }

/**
 * The address D-06 shows, in three parts so the screen can make the host bold: [prefix] (scheme, `//` and any user info, with its `@`), the [host] **as it is shown**
 * (a non-ASCII host as punycode) and [suffix] (the port, the path, the query). For a mail or phone address the host is empty and everything is in [prefix].
 */
class AddressParts(val prefix: String, val host: String, val suffix: String) {
    val text: String get() = prefix + host + suffix
}

/**
 * What a link address looks like to the person who must decide whether to open it (WO-6 round 2, rq-7b6b812bd8a4 MIN-1): **the address shown must read the same as the one
 * that opens.** So an address with a character that is not visible (a bidi control that reorders how it reads, a zero-width character, any other format or control
 * character) is **not shown at all: it is Unsupported** (the decision: refusing is simpler than escaping and a real link never needs them); so is one with a backslash
 * (browsers read it as a slash, and the host would be a different one from the one parsed here). A non-ASCII host is shown **as punycode**, so a look-alike name cannot pass
 * for another; a host with a percent-encoded character is refused too (it would show one way and open another); and the part that is made bold is **the host Android would open** (`https://bank.example@evil.example/` has the host `evil.example`, with `bank.example@`
 * shown plainly before it).
 */
object LinkAddress {
    /** True if [text] has a character that cannot be seen or that changes how text reads: format (bidi controls, zero-width, BOM), control, line and paragraph separators, private use, unassigned. */
    fun hasHiddenCharacters(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.getType(cp).toByte()) {
                Character.FORMAT, Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.PRIVATE_USE, Character.UNASSIGNED, Character.SURROGATE -> return true
            }
        }
        return false
    }

    /** The parts of a web ([web] true) or any other address to show, or null when it cannot be shown so that it reads as it opens. */
    fun parts(uri: String, web: Boolean): AddressParts? {
        val text = uri.trim()
        if (hasHiddenCharacters(text) || text.contains('\\')) return null
        if (!web) return AddressParts(text, "", "")
        val schemeEnd = text.indexOf("://")
        if (schemeEnd <= 0) return null
        val authorityStart = schemeEnd + 3
        var authorityEnd = text.length
        for (i in authorityStart until text.length) {
            if (text[i] == '/' || text[i] == '?' || text[i] == '#') {
                authorityEnd = i
                break
            }
        }
        val authority = text.substring(authorityStart, authorityEnd)
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at + 1) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        // the host ends at the port's colon (an IPv6 address in brackets has colons of its own)
        val hostEnd = if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return null else close + 1
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0 && hostPort.substring(colon + 1).all { it in '0'..'9' }) colon else hostPort.length
        }
        val host = hostPort.substring(0, hostEnd)
        val port = hostPort.substring(hostEnd)
        if (host.isEmpty()) return null
        // a percent-encoded host would be SHOWN as typed but OPENED decoded (`bank%2Eexample` opens `bank.example`): like a backslash, it is refused rather than shown differently from what opens (the review's NIT-1)
        if (host.contains('%')) return null
        val shown = if (host.all { it.code < 128 }) host else try {
            java.net.IDN.toASCII(host, java.net.IDN.ALLOW_UNASSIGNED)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return AddressParts(text.substring(0, authorityStart) + userInfo, shown, port + text.substring(authorityEnd))
    }
}

object LinkKinds {
    /** The kind of [uri]. The scheme is read case-insensitively and must be the whole of what comes before the first colon; a blank or schemeless address is Unsupported. */
    fun of(uri: String?): LinkKind {
        val text = uri?.trim().orEmpty()
        // an address that cannot be shown so that it reads as it opens is not one the app opens (LinkAddress)
        if (LinkAddress.hasHiddenCharacters(text) || text.contains('\\')) return LinkKind.Unsupported
        val colon = text.indexOf(':')
        if (colon <= 0) return LinkKind.Unsupported
        val scheme = text.substring(0, colon)
        // a scheme is a letter followed by letters, digits, plus, minus or dot: anything else (a path, "javascript:" hidden behind spaces) is not one
        if (!scheme[0].isLetter() || scheme.any { !(it.isLetterOrDigit() || it == '+' || it == '-' || it == '.') }) return LinkKind.Unsupported
        val rest = text.substring(colon + 1)
        return when (scheme.lowercase()) {
            "http", "https" -> if (rest.removePrefix("//").isNotBlank() && rest.startsWith("//") && LinkAddress.parts(text, web = true) != null) LinkKind.Web else LinkKind.Unsupported
            "mailto" -> if (rest.isNotBlank()) LinkKind.Mail else LinkKind.Unsupported
            "tel" -> if (rest.isNotBlank()) LinkKind.Phone else LinkKind.Unsupported
            else -> LinkKind.Unsupported
        }
    }
}

/** Builds the contents tree from the flat rows the engine process sends (depth first, with the depth of each row). Never throws on odd input. */
object OutlineTree {
    /** One row of the flat form: [depth] 0 for a top-level entry. [page] -1 for "goes nowhere inside the document". */
    class Row(val depth: Int, val title: String?, val page: Int)

    /**
     * The tree of [rows]. A row whose depth jumps by more than one (a broken outline) hangs under the nearest entry above it; a first row that is not top level is
     * made top level. A null or empty list gives an empty tree.
     */
    fun build(rows: List<Row>?): List<OutlineEntry> {
        if (rows.isNullOrEmpty()) return emptyList()
        class Node(val title: String, val page: Int?, val children: MutableList<Node> = mutableListOf())
        val roots = mutableListOf<Node>()
        val stack = ArrayList<Node>() // the open entries: stack[d] is the last entry at depth d
        for (row in rows) {
            val node = Node(row.title.orEmpty(), row.page.takeIf { it >= 0 })
            val depth = row.depth.coerceIn(0, stack.size)
            while (stack.size > depth) stack.removeAt(stack.size - 1)
            if (depth == 0) roots += node else stack[depth - 1].children += node
            stack += node
        }
        fun freeze(n: Node): OutlineEntry = OutlineEntry(n.title, n.page, n.children.map(::freeze))
        return roots.map(::freeze)
    }

    /** Every entry of [tree] in reading order with its depth, for the screen's list. */
    fun flatten(tree: List<OutlineEntry>?): List<Pair<Int, OutlineEntry>> {
        val out = ArrayList<Pair<Int, OutlineEntry>>()
        fun walk(entries: List<OutlineEntry>, depth: Int) {
            for (e in entries) {
                out += depth to e
                walk(e.children, depth + 1)
            }
        }
        walk(tree ?: emptyList(), 0)
        return out
    }
}
