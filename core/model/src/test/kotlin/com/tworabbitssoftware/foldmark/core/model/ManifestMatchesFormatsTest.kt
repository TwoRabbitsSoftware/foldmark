// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WO-28 step 1 (F-98 "Opening"): **the intent filters take exactly the types the app opens**, and the manifest asks for no permission (OD-33). The manifest is read as a file; the lists are [FileFormats]'s, the one
 * place that says which types are accepted, so a type added to one and not the other fails here.
 */
class ManifestMatchesFormatsTest {
    private val android = "http://schemas.android.com/apk/res/android"

    private fun manifest(): org.w3c.dom.Document {
        // the working directory of a module's unit tests is the module
        val file = listOf("../../app/src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).firstOrNull { it.isFile }
            ?: throw AssertionError("the manifest was not found from ${File(".").absoluteFile}")
        val factory = DocumentBuilderFactory.newInstance().also { it.isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file)
    }

    private class Filter(val action: String, val categories: List<String>, val data: List<Map<String, String>>)

    private fun filtersOfMain(): List<Filter> {
        val activities = manifest().getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as Element }.single { it.getAttributeNS(android, "name") == ".MainActivity" }
        val filters = main.getElementsByTagName("intent-filter")
        return (0 until filters.length).map { i ->
            val f = filters.item(i) as Element
            fun names(tag: String) = f.getElementsByTagName(tag).let { l -> (0 until l.length).map { (l.item(it) as Element).getAttributeNS(android, "name") } }
            val data = f.getElementsByTagName("data").let { l ->
                (0 until l.length).map { j ->
                    val d = l.item(j) as Element
                    val attrs = d.attributes
                    (0 until attrs.length).associate { attrs.item(it).localName to attrs.item(it).nodeValue }
                }
            }
            Filter(names("action").single(), names("category"), data)
        }
    }

    private fun typesOf(filter: Filter) = filter.data.mapNotNull { it["mimeType"] }

    @Test fun `Open with takes exactly the types of the table and nothing wider`() {
        val view = filtersOfMain().filter { it.action == "android.intent.action.VIEW" && typesOf(it).isNotEmpty() }.single()
        assertEquals(FileFormats.acceptedMimeTypes, typesOf(view).sorted())
        assertEquals("content addresses only (F-02)", listOf("content"), view.data.mapNotNull { it["scheme"] }.distinct())
        assertTrue("no wildcard type", typesOf(view).none { it.contains('*') })
        assertTrue("no JPEG XR", typesOf(view).none { it.contains("jxr") || it == "image/vnd.ms-photo" })
    }

    @Test fun `Share takes exactly the same types`() {
        val send = filtersOfMain().single { it.action == "android.intent.action.SEND" }
        assertEquals(FileFormats.acceptedMimeTypes, typesOf(send).sorted())
    }

    @Test fun `a provider that gives no type is matched by the extension of the table, and only that`() {
        val byName = filtersOfMain().single { it.action == "android.intent.action.VIEW" && typesOf(it).isEmpty() }
        assertEquals(listOf("content"), byName.data.mapNotNull { it["scheme"] }.distinct())
        assertTrue("no type is declared: this never matches an address that has one", byName.data.none { it.containsKey("mimeType") })
        // Android's simple path patterns have no character sets and are case sensitive: each extension is listed in lower case and in upper case
        val spelled = byName.data.mapNotNull { it["pathPattern"] }.map { pattern ->
            assertTrue(pattern, pattern.startsWith(".*\\\\."))
            pattern.removePrefix(".*\\\\.")
        }
        assertEquals("each extension twice", FileFormats.acceptedExtensions.size * 2, spelled.size)
        assertEquals(FileFormats.acceptedExtensions, spelled.filter { it == it.lowercase() }.sorted())
        assertEquals(FileFormats.acceptedExtensions.map { it.uppercase() }.sorted(), spelled.filter { it == it.uppercase() && it != it.lowercase() }.sorted())
    }

    @Test fun `look up asks which apps take text through one queries entry, which is not a permission`() {
        val doc = manifest()
        val queries = doc.getElementsByTagName("queries")
        assertEquals("one queries element (F-35)", 1, queries.length)
        val entry = queries.item(0) as Element
        assertEquals("it names no package and no provider: only the one intent", 0, entry.getElementsByTagName("package").length + entry.getElementsByTagName("provider").length)
        val intents = entry.getElementsByTagName("intent")
        assertEquals(1, intents.length)
        val intent = intents.item(0) as Element
        val actions = intent.getElementsByTagName("action")
        assertEquals(1, actions.length)
        assertEquals("android.intent.action.PROCESS_TEXT", (actions.item(0) as Element).getAttributeNS(android, "name"))
        val data = intent.getElementsByTagName("data")
        assertEquals(1, data.length)
        assertEquals("text/plain", (data.item(0) as Element).getAttributeNS(android, "mimeType"))
        assertEquals("no category and no scheme: only the type", 0, intent.getElementsByTagName("category").length)
    }

    @Test fun `the manifest asks for no permission`() {
        val doc = manifest()
        assertEquals("OD-07 and OD-33: no INTERNET and no storage permission, none at all", 0, doc.getElementsByTagName("uses-permission").length)
        assertEquals(0, doc.getElementsByTagName("uses-permission-sdk-23").length)
    }
}
