// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-28 phase A (F-98 "Opening", steps 1, 2 and 8), through the app's own open path with the real engine: **what the provider tells the app about a file** (its type and its name) reaches the engine and the
 * session, so Home's badge and D-04 say what the file is. The provider is the fake one; what it says about the file is replaced (`FoldmarkApp.typeLookup` and `nameLookup`), as a real provider that gives
 * a generic type, no name or a wrong one would. Sample text is place names.
 */
@RunWith(AndroidJUnit4::class)
class OtherTypesOpeningInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder get() = File(context.cacheDir, "other-opening")

    @Before fun setUp() {
        resetApp(compose)
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        resetApp(compose)
        folder.deleteRecursively()
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the app's coroutines run only while the test moves the Compose clock
            Thread.sleep(100)
        }
    }

    private fun sample(asset: String): ByteArray = Fixtures.copyOtherTo(context, asset, folder, asName = "blob").readBytes()

    private val words = "Čačak Ćuprija Đurđevdan Šabac Žabalj".toByteArray()

    /** Opens [bytes] through the app as a provider that says [mime] and [name] would give it; waits until the open ends (open or failed). */
    private fun openThroughTheApp(bytes: ByteArray, mime: String?, name: String?): Pair<DocumentSession, DocumentId> {
        val provider = DeviceProvider(context, "normal", bytes)
        app().typeLookup = { mime }
        app().nameLookup = { name ?: "" }
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        waitUntil("the open ends") { app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it is SessionState.Open || it is SessionState.Failed } }
        return app().sessions.peek(MAIN_WINDOW)!! to idOf(provider.address)
    }

    private fun closeIt() {
        compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("no document is open") { app().sessions.peek(MAIN_WINDOW) == null }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    // ---------------------------------------------------------------- the intent filters, as the system reads them (step 1)

    private fun appHandles(intent: android.content.Intent): Boolean =
        context.packageManager.queryIntentActivities(intent, 0).any { it.activityInfo.packageName == context.packageName && it.activityInfo.name.endsWith(".MainActivity") }

    private fun view(path: String, type: String?) = android.content.Intent(android.content.Intent.ACTION_VIEW).also { if (type != null) it.setDataAndType(Uri.parse("content://com.example.files/docs/$path"), type) else it.data = Uri.parse("content://com.example.files/docs/$path") }

    /** The system's own answer: which Open with and Share intents Foldmark is offered for (exactly F-98's types; never a wildcard; no JPEG XR; a name with an extension when the provider gives no type). */
    @Test fun theIntentFiltersTakeTheTableAndNothingWiderAsTheSystemReadsThem() {
        for (type in listOf("application/pdf", "application/epub+zip", "text/plain", "text/markdown", "image/png", "image/svg+xml", "image/x-portable-floatmap", "application/vnd.ms-xpsdocument")) {
            assertTrue("Open with $type", appHandles(view("Cacak", type)))
            assertTrue("Share $type", appHandles(android.content.Intent(android.content.Intent.ACTION_SEND).setType(type)))
        }
        for (type in listOf("application/octet-stream", "application/vnd.oasis.opendocument.text", "text/csv", "image/webp", "image/vnd.ms-photo", "image/jxr", "application/x-thing-we-never-heard-of", "video/mp4")) {
            assertFalse("Open with $type is not offered", appHandles(view("Cacak", type)))
            assertFalse("Share $type is not offered", appHandles(android.content.Intent(android.content.Intent.ACTION_SEND).setType(type)))
        }
        // a provider that gives no type: the name's extension, in lower or upper case (Android's simple patterns have no character sets: a mixed case name is the picker's)
        for (name in listOf("Cacak%20Cuprija.epub", "Cacak.EPUB", "Sabac.docx", "Zabalj.txt", "Ljig.pdf", "Valjevo.jp2", "Uzice.fb2")) assertTrue("Open with a name $name and no type", appHandles(view(name, null)))
        for (name in listOf("Cacak.odt", "Sabac.jxr", "Zabalj.webp", "Ljig.csv", "Valjevo", "Uzice.epub.bak")) assertFalse("Open with a name $name and no type is not offered", appHandles(view(name, null)))
    }

    // ---------------------------------------------------------------- the general Office badge (step 8)

    /** MuPDF names all four Office formats alike: with no extension and a generic type the badge is "Office", never a guessed DOCX; a name that says which one says so. */
    @Test fun aSpreadsheetOpenedWithAGenericTypeAndNoExtensionIsOfficeAndWithItsNameIsExcel() {
        val xlsx = sample("sample.xlsx")
        val (session, id) = openThroughTheApp(xlsx, "application/octet-stream", "Zabalj")
        assertTrue("the spreadsheet opened: ${session.state.value}", session.state.value is SessionState.Open)
        assertEquals(DocumentFormat.Office, session.format.value)
        assertEquals("Office", session.format.value.badge)
        waitUntil("Home's list knows the format") { app().home.store.entry(id)?.format == DocumentFormat.Office }
        closeIt()
        val (named, namedId) = openThroughTheApp(xlsx, "application/octet-stream", "Zabalj.xlsx")
        assertEquals(DocumentFormat.Excel, named.format.value)
        waitUntil("Home's list knows the format") { app().home.store.entry(namedId)?.format == DocumentFormat.Excel }
    }

    // ---------------------------------------------------------------- D-04 by what the app was told (step 8)

    /** A file named `.epub` and typed `application/epub+zip` that is not an EPUB: D-04 names the type; F-05's own case (a non-PDF named `.pdf`) is as it was; neither a name nor a type is the general text. */
    @Test fun whatDFourSaysDependsOnWhatTheAppWasToldAboutTheFile() {
        fun failed(mime: String?, name: String?): SessionState.Failed {
            val (session, _) = openThroughTheApp(words, mime, name)
            val state = session.state.value
            closeIt()
            return state as? SessionState.Failed ?: throw AssertionError("did not fail: $state")
        }
        assertEquals("named and typed EPUB, but not one", SessionState.Failed(CannotOpenReason.NotSupported, "EPUB"), failed("application/epub+zip", "Cacak.epub"))
        assertEquals("F-05 stays: a non-PDF named .pdf and typed as a PDF", SessionState.Failed(CannotOpenReason.NotAPdf), failed("application/pdf", "Cuprija.pdf"))
        assertEquals("a .pdf name with a generic type: still told it is a PDF", SessionState.Failed(CannotOpenReason.NotAPdf), failed("application/octet-stream", "Sabac.pdf"))
        assertEquals("a .pdf name and no type", SessionState.Failed(CannotOpenReason.NotAPdf), failed(null, "Zabalj.pdf"))
        assertEquals("a format F-98 does not read, named by its extension", SessionState.Failed(CannotOpenReason.NotSupported, "ODT"), failed("application/octet-stream", "Ljig.odt"))
        assertEquals("neither a name nor a type: the general text", SessionState.Failed(CannotOpenReason.NotSupported, null), failed(null, null))
    }

    // ---------------------------------------------------------------- Home's badge, with a real touch (step 2)

    /** An EPUB and a PDF opened and closed: Home shows "EPUB" on the book and nothing on the PDF; a real tap on the book's row opens it. */
    @Test fun homeShowsTheTypeOnABookAndNothingOnAPdfAndARealTapOpensTheBook() {
        val (epubSession, epubId) = openThroughTheApp(sample("sample.epub"), "application/epub+zip", "Cacak.epub")
        assertEquals(DocumentFormat.Epub, epubSession.format.value)
        waitUntil("Home's list knows the book") { app().home.store.entry(epubId)?.format == DocumentFormat.Epub }
        closeIt()
        val pdfBytes = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val (pdfSession, pdfId) = openThroughTheApp(pdfBytes, "application/pdf", "Cuprija.pdf")
        assertEquals(DocumentFormat.Pdf, pdfSession.format.value)
        waitUntil("Home's list knows the PDF") { app().home.store.entry(pdfId)?.pageCount == 3 }
        closeIt()
        // from here a tap on the book's row reaches the provider as the book (an EPUB), not the PDF's type
        app().typeLookup = { "application/epub+zip" }
        app().nameLookup = { "Cacak.epub" }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(30_000) { exists(HomeTags.SCREEN) && exists(HomeTags.row(epubId)) && exists(HomeTags.row(pdfId)) }
            compose.waitForIdle()
            assertTrue("the book has a badge", exists(HomeTags.badge(epubId)))
            assertEquals("EPUB", node(HomeTags.badge(epubId)).config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text })
            assertFalse("a PDF has none", exists(HomeTags.badge(pdfId)))
            RealTouch.tap(node(HomeTags.row(epubId)))
            waitUntil("the book opened") { app().sessions.peek(MAIN_WINDOW)?.let { it.id == epubId && it.state.value is SessionState.Open } == true }
            compose.waitUntil(30_000) { exists(ViewerTags.page(0)) }
            assertEquals(DocumentFormat.Epub, app().sessions.peek(MAIN_WINDOW)!!.format.value)
            scenario.onActivity { } // the screen is still up
        }
    }
}
