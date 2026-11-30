// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.feature.settings.R
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpEnvironment
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpNavigation
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpRoute
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpScreens
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTopicId
import com.tworabbitssoftware.foldmark.feature.settings.help.LegalNotices
import com.tworabbitssoftware.foldmark.feature.settings.help.LibraryLicence
import com.tworabbitssoftware.foldmark.feature.settings.help.LicenceCatalogue
import com.tworabbitssoftware.foldmark.feature.settings.help.SourceCode
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * S-09 Help and about as the reader sees it (F-87, 04 S-09, WO-14): the Help topics and their texts (the uninstall sentence, no "never loses"), About (the name, the version, the publisher, the source
 * link, no "Report a problem"), the licence screen (exactly Foldmark, MuPDF, the five fonts and the other libraries) with every full text read from the app's own assets, and the list of libraries the build
 * wrote. The Accessibility Test Framework runs on each page, and each page is shown in light, in dark and at 200% text (screenshots in the evidence folder).
 */
class HelpScreensTest {
    /** A GitHub address of any owner but the organization: github.com/<owner>/, <owner>.github.io, githubusercontent.com/<owner>/ (ignoring case). */
    private val otherGitHubOwner = Regex(
        "github\\.com/(?!TwoRabbitsSoftware/)|(?<!TwoRabbitsSoftware)\\.github\\.io|githubusercontent\\.com/(?!TwoRabbitsSoftware/)",
        RegexOption.IGNORE_CASE,
    )

    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** The app's real help environment (its assets: the licence texts and the build's list of libraries), with a fixed version and a browser that is only counted. */
    private class Env(private val real: HelpEnvironment) : HelpEnvironment by real {
        override val version = "7.8.9-test"
        var opened = 0
        var hasBrowser = true

        /** The fonts the build found, or null for the real build's. */
        var fonts: Set<String>? = null

        override suspend fun bundledFonts(): Set<String> = fonts ?: real.bundledFonts()

        override fun openSourceCode(): Boolean {
            opened++
            return hasBrowser
        }
    }

    private val env = Env(app().helpEnvironment)
    private val navigation = HelpNavigation()

    private fun show(first: HelpRoute = HelpRoute.Topics, dark: Boolean = false, fontScale: Float = 1f, environment: HelpEnvironment = env) {
        navigation.open(first)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FoldmarkTheme(darkTheme = dark) { HelpScreens(navigation, environment) }
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)

    /** Scrolls the node into view if its page scrolls; a page that fits the screen has nothing to scroll (and does not offer it). */
    private fun SemanticsNodeInteraction.reveal() = apply { runCatching { performScrollTo() } }

    private fun tapped(t: String) {
        tag(t).reveal().performClick()
        compose.waitForIdle()
    }

    /** The texts come from files and from the build, read off the main thread: wait for them. */
    private fun waitFor(what: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(20_000) { condition() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun shot(name: String) {
        val bitmap: Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(context.getExternalFilesDir("evidence"), "help-screens").also { it.mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------------------------------------------------------------- Help: the topics

    @Test fun theTopicsListShowsEveryTopicOfF87AndEachOpensItsPageAndBackReturns() {
        show()
        // the design's nine topics and the one F-87 adds (cover and retype versus redaction), in order
        assertEquals(
            listOf("open", "read", "search", "markup", "sign", "save", "drawn", "hide", "xfa", "privacy"),
            HelpTopicId.entries.map { it.key },
        )
        for (topic in HelpTopicId.entries) {
            tag(HelpTags.topic(topic)).reveal().assertIsDisplayed()
            compose.onNodeWithText(text(topic.title)).assertExists()
        }
        for (topic in HelpTopicId.entries) {
            tapped(HelpTags.topic(topic))
            tag(HelpTags.TOPIC_TEXT).assertIsDisplayed()
            compose.onNodeWithText(text(topic.intro)).assertExists()
            for (section in topic.sections) {
                compose.onNodeWithText(text(section.heading)).assertExists()
                compose.onNodeWithText(text(section.body)).assertExists()
            }
            tapped(HelpTags.BACK)
            assertTrue("Back from ${topic.key} shows the topics", exists(HelpTags.topic(HelpTopicId.Open)))
        }
        assertEquals("Back always came back to the first page", listOf<HelpRoute>(HelpRoute.Topics), navigation.stack.value)
    }

    @Test fun saveAndRecoverSaysTheUninstallSentenceAndDoesNotPromiseToNeverLoseWork() {
        show(HelpRoute.Topic(HelpTopicId.Save))
        compose.onNodeWithText("Foldmark keeps your changes safe on this phone as you work", substring = true).assertExists()
        compose.onNodeWithText("Uninstalling Foldmark or clearing its storage deletes unsaved changes and unfinished saves.", substring = true).assertExists()
        // every word of the page, as the screen reader gets it
        val shown = HelpTopicId.Save.let { listOf(text(it.intro)) + it.sections.flatMap { s -> listOf(text(s.heading), text(s.body)) } }.joinToString(" ")
        for (promise in listOf("never loses", "never lose", "never lost", "can't be lost", "cannot be lost", "guarantee")) {
            assertFalse("Save and recover must not say \"$promise\": $shown", shown.contains(promise, ignoreCase = true))
        }
    }

    @Test fun noTextOfHelpAboutOrTheLicencesCarriesAPlaceholderAPromiseOrAFontThatIsNotBundled() {
        val strings = R.string::class.java.fields.filter { f -> listOf("help_", "about_", "licences_", "libraries_", "menu_help", "settings_help", "settings_about").any { f.name.startsWith(it) } }
        assertTrue("the texts of S-09 were found by name", strings.size > 100)
        for (field in strings) {
            val value = context.getString(field.getInt(null))
            for (forbidden in listOf("[APP NAME]", "Report a problem", "JetBrains", "never loses", "TODO", "lorem")) {
                assertFalse("${field.name} must not contain \"$forbidden\": $value", value.contains(forbidden, ignoreCase = true))
            }
            // no GitHub address but the organization's (a private repository's owner is never named in a text): github.com/<owner>, <owner>.github.io and
            // raw.githubusercontent.com/<owner> (the reviewer's NIT-3 in rq-63eff07f78c7)
            assertFalse("${field.name} must not link to another GitHub owner: $value", otherGitHubOwner.containsMatchIn(value))
        }
    }

    // ---------------------------------------------------------------- About

    @Test fun aboutShowsTheNameTheVersionThePublisherAndTheSourceLinkWithNoReportAProblem() {
        show(HelpRoute.About)
        tag(HelpTags.ABOUT_SCREEN).assertIsDisplayed()
        compose.onNodeWithText("Foldmark").assertExists()
        tag(HelpTags.ABOUT_VERSION).assertExists()
        compose.onNodeWithText("Version 7.8.9-test").assertExists()
        for (point in listOf("Free and open source", "Works fully offline", "No account, no ads, no tracking", "Sends nothing unless you share a file")) compose.onNodeWithText(point).assertExists()
        // the source link says it opens a browser and needs a connection, and names the organisation's repository
        compose.onNodeWithText("github.com/TwoRabbitsSoftware/foldmark", substring = true).assertExists()
        compose.onNodeWithText("opens in your browser and needs a connection", substring = true).assertExists()
        // the licence line (OD-19)
        compose.onNodeWithText("GNU Affero General Public License 3.0 or later", substring = true).assertExists()
        // no "Report a problem" and no placeholder name, anywhere on the page
        for (forbidden in listOf("Report a problem", "[APP NAME]", "report a problem")) {
            assertEquals("About has no \"$forbidden\"", 0, compose.onAllNodesWithText(forbidden, substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        // the publisher's illustration is decorative (hidden from TalkBack), and the text carries the name
        tag(HelpTags.ABOUT_ILLUSTRATION).reveal().assertExists()
        assertFalse("the illustration has no spoken description", tag(HelpTags.ABOUT_ILLUSTRATION).fetchSemanticsNode().config.contains(SemanticsProperties.ContentDescription))
        tag(HelpTags.ABOUT_MADE_BY).reveal().assertIsDisplayed()
        assertEquals(listOf("Made by TwoRabbitsSoftware"), compose.onNodeWithTag(HelpTags.ABOUT_MADE_BY).fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        // and the words drawn are the same, with the space between them (an XML string loses a space at its end: this was seen in the first screenshot)
        assertEquals("Made by TwoRabbitsSoftware", tag(HelpTags.ABOUT_MADE_BY).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text })
    }

    /** The words of a node as a person reads them. */
    private fun wordsOf(tagName: String) = tag(tagName).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }

    /**
     * The AGPL's "Appropriate Legal Notices" (section 0 and 5(d), F-87 cycle 51, the review of WO-14 MIN-1): About shows a copyright notice and the no-warranty statement, in exactly these words, under
     * the licence row, with nothing to tap.
     */
    @Test fun aboutShowsTheCopyrightNoticeAndTheNoWarrantyStatementUnderTheLicenceRow() {
        show(HelpRoute.About)
        tag(HelpTags.ABOUT_NOTICE).reveal().assertIsDisplayed()
        assertEquals("Copyright © 2026 TwoRabbitsSoftware.", wordsOf(HelpTags.ABOUT_NOTICE_COPYRIGHT))
        assertEquals(
            "Foldmark comes with ABSOLUTELY NO WARRANTY. It is free software: you may share and change it under the GNU Affero General Public License, version 3 or later.",
            wordsOf(HelpTags.ABOUT_NOTICE_WARRANTY),
        )
        assertEquals("the year and the holder come from one place", "Copyright © ${LegalNotices.COPYRIGHT_YEAR} ${LegalNotices.HOLDER}.", wordsOf(HelpTags.ABOUT_NOTICE_COPYRIGHT))
        // under the licence row, above the next row
        val licenceBottom = tag(HelpTags.ABOUT_LICENCE).fetchSemanticsNode().boundsInRoot.bottom
        val noticeTop = tag(HelpTags.ABOUT_NOTICE).fetchSemanticsNode().boundsInRoot.top
        val licencesTop = tag(HelpTags.ABOUT_LICENCES).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the notice is under the licence row ($licenceBottom, $noticeTop)", noticeTop >= licenceBottom - 1f)
        assertTrue("and above the open-source licences row ($noticeTop, $licencesTop)", tag(HelpTags.ABOUT_NOTICE).fetchSemanticsNode().boundsInRoot.bottom <= licencesTop + 1f)
    }

    /** The two Mark up sentences that the spec corrects (F-41, F-43), and the Save and recover sentence that names what comes back (the review of WO-14, MIN-2 and NIT-2). */
    @Test fun theMarkUpAndSaveAndRecoverSentencesSayWhatTheSpecSays() {
        show(HelpRoute.Topic(HelpTopicId.Markup))
        compose.onNodeWithText("Highlight, underline or strike out the words you choose, or mark them with a squiggly line.", substring = true).assertExists() // Squiggly is there too (cycle 64 round 2)
        compose.onNodeWithText("The eraser removes a whole stroke at a touch.", substring = true).assertExists()
        compose.onNodeWithText("In annotate mode, tap a mark to change its colour or delete it. Drawings can also be moved and resized.", substring = true).assertExists()
        // what Delete removes (F-43, cycle 55): the heading and the sentence, in this order's words, last in the topic
        compose.onNodeWithText("What Delete removes").assertExists()
        compose.onNodeWithText("Delete takes a mark off the page. Its text can still be read inside the file with PDF tools; a later version will let you remove it for good.", substring = true).assertExists()
        assertEquals("the heading and the sentence come last", listOf(R.string.help_markup_4_h to R.string.help_markup_4), HelpTopicId.Markup.sections.takeLast(1).map { it.heading to it.body })
        val markUp = HelpTopicId.Markup.sections.joinToString(" ") { text(it.body) }
        for (old in listOf("takes away parts", "move it, change it")) assertFalse("Mark up no longer says \"$old\": $markUp", markUp.contains(old))
        compose.runOnUiThread { navigation.open(HelpRoute.Topic(HelpTopicId.Save)) }
        compose.waitForIdle()
        compose.onNodeWithText("your changes kept by then come back the next time you open the file.", substring = true).assertExists()
        val save = HelpTopicId.Save.sections.joinToString(" ") { text(it.body) }
        assertFalse("Save and recover does not say that every change comes back: $save", save.contains("your changes come back"))
    }

    @Test fun theSourceLinkOpensTheBrowserAndAPhoneWithoutOneIsToldSo() {
        show(HelpRoute.About)
        tapped(HelpTags.ABOUT_SOURCE)
        assertEquals("the browser was asked once", 1, env.opened)
        assertFalse("nothing is said when the browser opened", exists(HelpTags.NO_BROWSER))
        env.hasBrowser = false
        tapped(HelpTags.ABOUT_SOURCE)
        assertEquals(2, env.opened)
        assertTrue("the phone has no browser: the reader is told, with the address", exists(HelpTags.NO_BROWSER))
        assertEquals("it says what is wrong and gives the address", 1, compose.onAllNodesWithText(text(R.string.about_no_browser), useUnmergedTree = true).fetchSemanticsNodes().size)
        tapped(HelpTags.NO_BROWSER_OK)
        assertFalse(exists(HelpTags.NO_BROWSER))
    }

    @Test fun theRealSourceLinkIsAViewIntentForTheOrganisationsRepository() {
        val helped = app().helpEnvironment
        val started = ArrayList<android.content.Intent>()
        val before = helped.launch
        try {
            helped.launch = { started += it }
            assertTrue(helped.openSourceCode())
        } finally {
            helped.launch = before
        }
        val intent = started.single()
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals("https://github.com/TwoRabbitsSoftware/foldmark", intent.data.toString())
        assertEquals(SourceCode.URL, intent.data.toString())
        try {
            helped.launch = { throw android.content.ActivityNotFoundException() }
            assertFalse("a phone with no browser is reported, not crashed", helped.openSourceCode())
        } finally {
            helped.launch = before
        }
    }

    @Test fun aboutsRowsOpenTheLicenceTheListOfLicencesAndThePrivacyStatementAndBackReturnsToAbout() {
        show(HelpRoute.About)
        tapped(HelpTags.ABOUT_LICENCE)
        waitFor("the AGPL text") { compose.onAllNodesWithText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true).fetchSemanticsNodes().isNotEmpty() }
        tapped(HelpTags.BACK)
        tapped(HelpTags.ABOUT_LICENCES)
        assertTrue(exists(HelpTags.LICENCES_SCREEN))
        tapped(HelpTags.BACK)
        tapped(HelpTags.ABOUT_PRIVACY)
        compose.onNodeWithText(text(HelpTopicId.Privacy.intro)).assertExists()
        compose.onNodeWithContentDescription("Back to About").assertExists()
        tapped(HelpTags.BACK)
        assertTrue("back on About", exists(HelpTags.ABOUT_SCREEN))
    }

    @Test fun theTopicsListReachesAboutToo() {
        show()
        tapped(HelpTags.ABOUT_ROW)
        assertTrue(exists(HelpTags.ABOUT_SCREEN))
        tapped(HelpTags.BACK)
        assertTrue("Back from About, reached from Help, is Help", exists(HelpTags.topic(HelpTopicId.Open)))
    }

    // ---------------------------------------------------------------- the licences

    /** The licence rows on the screen, in order. */
    private fun licenceRows(): List<String> = compose.onAllNodes(SemanticsMatcher("a licence row") { it.config.contains(SemanticsProperties.TestTag) && it.config[SemanticsProperties.TestTag].startsWith("licence-row-") }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("licence-row-") }

    /** F-87: the licence screen lists a font only when its file is in the app, so it is true at every stage. The real build says which fonts its files are. */
    @Test fun theLicenceListHasFoldmarkMuPdfTheOtherLibrariesAndOnlyTheFontsWhoseFilesAreInTheApp() {
        show(HelpRoute.Licences)
        val bundled = runBlocking { app().helpEnvironment.bundledFonts() }
        assertTrue("the build names only fonts the catalogue has a row for: $bundled", LicenceCatalogue.fonts.map { it.id }.containsAll(bundled))
        val expected = listOf("foldmark", "mupdf", "mupdf-fonts") + LicenceCatalogue.listedFonts(bundled).map { it.id } + "libraries"
        assertTrue("Inter's file is in the app (WO-26), so its row shows by itself: $expected", "inter" in expected)
        waitFor("the rows") { licenceRows() == expected }
        assertEquals("exactly these rows", expected, licenceRows())
        for (id in expected) tag(HelpTags.licence(id)).reveal().assertIsDisplayed()
        assertEquals("no font that is not bundled", 0, compose.onAllNodesWithText("JetBrains", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals("no font that is not bundled", 0, compose.onAllNodesWithText("Source Serif", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        // MuPDF: its name, its licence and the version the build says
        val mupdf = runBlocking { app().helpEnvironment.libraries() }.single { it.module == LicenceCatalogue.MUPDF_MODULE }
        assertEquals("agpl-3.0", mupdf.licence)
        waitFor("MuPDF's version from the build") { compose.onAllNodesWithText("version ${mupdf.version}", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.licences_mupdf_note, mupdf.version)).assertExists()
    }

    @Test fun withNoFontFileInTheAppTheLicenceListHasNoFontRow() {
        env.fonts = emptySet()
        show(HelpRoute.Licences)
        waitFor("the rows") { licenceRows().isNotEmpty() }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(listOf("foldmark", "mupdf", "mupdf-fonts", "libraries"), licenceRows())
        for (font in listOf("Inter", "Dancing Script", "Caveat", "Open Sans", "Homemade Apple")) {
            assertEquals("$font has no file, so no row", 0, compose.onAllNodesWithText(font, substring = true).fetchSemanticsNodes().size)
        }
    }

    @Test fun aFontWhoseFileIsInTheAppIsListedWithItsLicenceAndOnlyThat() {
        env.fonts = setOf("homemade-apple", "inter")
        show(HelpRoute.Licences)
        waitFor("the rows") { licenceRows() == listOf("foldmark", "mupdf", "mupdf-fonts", "inter", "homemade-apple", "libraries") }
        compose.onNodeWithText("Inter").assertExists()
        compose.onNodeWithText("SIL Open Font License 1.1").assertExists() // Inter's
        compose.onNodeWithText("Homemade Apple").assertExists()
        compose.onNodeWithText("Apache License 2.0").assertExists() // Homemade Apple's
        assertEquals("a font with no file is not listed", 0, compose.onAllNodesWithText("Dancing Script", substring = true).fetchSemanticsNodes().size)
        tapped(HelpTags.licence("homemade-apple"))
        waitFor("its text") { compose.onAllNodesWithText("Apache License", substring = true).fetchSemanticsNodes().isNotEmpty() } // the first paragraph: a long text is drawn paragraph by paragraph, the font's own notice is at its end
    }

    /** The PostScript names of the CFF fonts inside a native library, as the fonts carry them (their Name INDEX): MuPDF's built-in fonts are stored as CFF. */
    private fun cffFontNames(library: ByteArray): List<String> {
        val names = ArrayList<String>()
        var i = 0
        while (i < library.size - 16) {
            // a CFF header: major 1, minor 0, header size 4, offset size 1 to 4; then the Name INDEX with one name
            if (library[i].toInt() == 1 && library[i + 1].toInt() == 0 && library[i + 2].toInt() == 4 && library[i + 3].toInt() in 1..4 && library[i + 4].toInt() == 0 && library[i + 5].toInt() == 1 && library[i + 6].toInt() in 1..2) {
                val offSize = library[i + 6].toInt()
                fun offset(k: Int): Int { var v = 0; repeat(offSize) { v = (v shl 8) or (library[i + 7 + k * offSize + it].toInt() and 0xFF) }; return v }
                val first = offset(0)
                val second = offset(1)
                val base = i + 7 + 2 * offSize - 1
                if (first == 1 && second in 2..80 && base + second < library.size) {
                    val name = String(library, base + first, second - first, Charsets.ISO_8859_1)
                    if (name.all { it.isLetterOrDigit() || it == '-' }) names += name
                }
            }
            i++
        }
        return names
    }

    /** F-87: the fonts the licence screen lists under MuPDF are the fonts that are really inside the installed library (not the strings in it): read from the APK of this phone, for its own processor type. */
    @Test fun theFontsListedInsideMuPdfAreExactlyTheFontsInTheInstalledLibrary() {
        val abi = android.os.Build.SUPPORTED_ABIS.first { abi -> java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { it.getEntry("lib/$abi/libmupdf_java.so") != null } }
        val library = java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { zip -> zip.getInputStream(zip.getEntry("lib/$abi/libmupdf_java.so")).readBytes() }
        val inside = cffFontNames(library).sorted()
        val listed = context.assets.open("licenses/mupdf-fonts.txt").bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.substringAfter("=").trim() }.sorted()
        assertEquals("the 14 fonts of the standard PDF set are the ones inside the library of this phone ($abi)", listed, inside)
        assertEquals(14, listed.size)
    }

    @Test fun theFontsInsideMuPdfAreListedUnderMuPdfsRowAndEachOpensItsFullText() {
        show(HelpRoute.Licences)
        waitFor("the rows") { licenceRows().isNotEmpty() }
        // under MuPDF's own row
        val rows = licenceRows()
        assertEquals("the row comes right after MuPDF's", rows.indexOf("mupdf") + 1, rows.indexOf("mupdf-fonts"))
        tapped(HelpTags.licence("mupdf-fonts"))
        assertTrue(exists(HelpTags.MUPDF_FONTS_SCREEN))
        assertEquals(
            listOf("mupdf-font-nimbus-sans", "mupdf-font-nimbus-roman", "mupdf-font-nimbus-mono", "mupdf-font-standard-symbols", "mupdf-font-dingbats", "mupdf-font-exception"),
            licenceRows(),
        )
        for (family in listOf("Nimbus Sans", "Nimbus Roman", "Nimbus Mono PS", "Standard Symbols PS", "Dingbats")) compose.onNodeWithText(family).assertExists()
        // both statements of the fonts' licence are on the page: MuPDF's (the OFL) and the publisher's own (the AGPL with its exception)
        compose.onNodeWithText("MuPDF’s sources give them under the SIL Open Font License 1.1", substring = true).assertExists()
        compose.onNodeWithText("GNU Affero General Public License with an exception", substring = true).assertExists()
        // each row opens its full text, and Back returns to the page
        for ((id, words) in listOf("mupdf-font-dingbats" to "Copyright 2016 by (URW)++ Design & Development", "mupdf-font-exception" to "As a special exception")) {
            tapped(HelpTags.licence(id))
            waitFor("the text of $id") { compose.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() }
            tapped(HelpTags.BACK)
            assertTrue("back on the fonts page", exists(HelpTags.MUPDF_FONTS_SCREEN))
        }
        tapped(HelpTags.BACK)
        assertTrue("and back on the licence list", exists(HelpTags.LICENCES_SCREEN))
    }

    @Test fun everyLicenceOpensItsFullTextFromTheAppsOwnFiles() {
        val firstWords = mapOf(
            "foldmark" to "GNU AFFERO GENERAL PUBLIC LICENSE",
            "mupdf" to "GNU AFFERO GENERAL PUBLIC LICENSE",
            "mupdf-font-nimbus-sans" to "Copyright 2016 by (URW)++ Design & Development",
            "mupdf-font-nimbus-roman" to "Copyright 2016 by (URW)++ Design & Development",
            "mupdf-font-nimbus-mono" to "Copyright 2016 by (URW)++ Design & Development",
            "mupdf-font-standard-symbols" to "Copyright 2016 by (URW)++ Design & Development",
            "mupdf-font-dingbats" to "Copyright 2016 by (URW)++ Design & Development",
            "mupdf-font-exception" to "The font and related files in this directory are distributed under the GNU AFFERO GENERAL PUBLIC LICENSE",
            "inter" to "Copyright (c) 2016 The Inter Project Authors",
            "dancing-script" to "Copyright 2016 The Dancing Script Project Authors",
            "caveat" to "Copyright 2014 The Caveat Project Authors",
            "homemade-apple" to "Apache License",
            "open-sans" to "Copyright 2020 The Open Sans Project Authors",
            "libraries" to "Apache License",
        )
        assertEquals("every entry is checked", LicenceCatalogue.all.map { it.id }.toSet(), firstWords.keys)
        for ((id, words) in firstWords) {
            navigation.open(HelpRoute.LicenceText(id))
            if (id == firstWords.keys.first()) compose.setContent { FoldmarkTheme { HelpScreens(navigation, env) } }
            waitFor("the text of $id") { compose.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() }
            tag(HelpTags.TITLE).assertTextEquals(text(LicenceCatalogue.byId(id)!!.title))
            assertFalse("the text of $id was read", exists("licence-text-missing") || compose.onAllNodesWithText(text(R.string.licences_text_missing), substring = true).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test fun theBundledLicenceFilesAreTheWholeTexts() {
        val real = app().helpEnvironment
        fun read(name: String) = runBlocking { real.licenceText(name) }
        val agpl = read("agpl-3.0.txt")!!
        assertTrue(agpl.contains("GNU AFFERO GENERAL PUBLIC LICENSE") && agpl.contains("Version 3, 19 November 2007") && agpl.contains("END OF TERMS AND CONDITIONS") && agpl.contains("How to Apply These Terms to Your New Programs"))
        for ((file, owner) in listOf("ofl-inter.txt" to "Inter Project Authors", "ofl-dancing-script.txt" to "Dancing Script Project Authors", "ofl-caveat.txt" to "Caveat Project Authors", "ofl-open-sans.txt" to "Open Sans Project Authors")) {
            val ofl = read(file)!!
            assertTrue("$file names its authors", ofl.contains(owner))
            assertTrue("$file is the SIL OFL 1.1 in full", ofl.contains("SIL OPEN FONT LICENSE Version 1.1") && (ofl.contains("PERMISSION & CONDITIONS") || ofl.contains("PERMISSION AND CONDITIONS")) && ofl.contains("DISCLAIMER") && ofl.contains("IN THE FONT SOFTWARE"))
        }
        val homemade = read("apache-2.0-homemade-apple.txt")!!
        assertTrue("Homemade Apple's file is the Apache 2.0 text with the font's own notice", homemade.contains("Apache License") && homemade.contains("END OF TERMS AND CONDITIONS") && homemade.contains("Font Diner, Inc."))
        val apache = read("apache-2.0.txt")!!
        assertTrue(apache.contains("Apache License") && apache.contains("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION") && apache.contains("END OF TERMS AND CONDITIONS"))
        assertEquals("a file that is not there is null, not a crash", null, read("no-such-file.txt"))
    }

    @Test fun theLibraryListIsTheBuildsOwnListWithALicenceForEveryLibrary() {
        val libraries: List<LibraryLicence> = runBlocking { app().helpEnvironment.libraries() }
        assertTrue("the build lists its libraries: ${libraries.size}", libraries.size > 50)
        assertEquals("no library twice", libraries.size, libraries.map { it.module }.toSet().size)
        for (library in libraries) {
            assertTrue("${library.module} has a version", library.version.isNotBlank())
            assertTrue("${library.module} has a recorded licence: ${library.licence}", library.licence in setOf("apache-2.0", "agpl-3.0"))
        }
        assertNotNull("MuPDF is there", libraries.firstOrNull { it.module == LicenceCatalogue.MUPDF_MODULE })
        for (module in listOf("androidx.core:core", "androidx.compose.ui:ui", "androidx.activity:activity", "org.jetbrains.kotlin:kotlin-stdlib", "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm")) {
            assertNotNull("$module (a library the app uses) is listed", libraries.firstOrNull { it.module == module })
        }
    }

    @Test fun otherLibrariesListsTheBuildsLibrariesWithTheirLicenceAndAWayToReadIt() {
        show(HelpRoute.Libraries)
        val libraries = runBlocking { app().helpEnvironment.libraries() }.filter { it.module != LicenceCatalogue.MUPDF_MODULE }
        waitFor("the list") { exists(HelpTags.LIBRARIES_READ_LICENCE) }
        compose.onNodeWithText(text(R.string.libraries_read_apache)).assertExists()
        assertTrue("the first libraries are on the screen", compose.onAllNodes(hasTestTag(HelpTags.LIBRARY_LINE), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // the last library of the list is reachable by scrolling, so none is cut off
        val last = libraries.groupBy { it.licence }.getValue("apache-2.0").last()
        compose.onNodeWithText(last.module).reveal().assertIsDisplayed()
        tapped(HelpTags.LIBRARIES_READ_LICENCE)
        waitFor("the Apache text") { compose.onAllNodesWithText("Apache License", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    // ---------------------------------------------------------------- the checks of the whole screen

    @Test fun theAccessibilityChecksPassOnEveryPage() {
        val pages = listOf(
            HelpRoute.Topics, HelpRoute.Topic(HelpTopicId.Save), HelpRoute.Topic(HelpTopicId.Privacy), HelpRoute.About, HelpRoute.Licences, HelpRoute.Libraries, HelpRoute.LicenceText(LicenceCatalogue.FOLDMARK),
        )
        show(pages.first())
        for (page in pages) {
            compose.runOnUiThread { navigation.open(page) }
            compose.waitForIdle()
            if (page is HelpRoute.LicenceText) waitFor("the licence text") { compose.onAllNodesWithText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(300)
            compose.waitForIdle()
            compose.checkAccessibility()
        }
    }

    /** Each page in light, in dark and at 200% text: nothing is cut off (the last row and the footer can be scrolled to), and the screenshots go to the evidence folder. */
    @Test fun everyPageIsReadableInLightInDarkAndAtDoubleTextSize() {
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        navigation.open(HelpRoute.Topics)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) { FoldmarkTheme(darkTheme = dark) { HelpScreens(navigation, env) } }
        }
        val pages = listOf(
            "topics" to HelpRoute.Topics, "save-and-recover" to HelpRoute.Topic(HelpTopicId.Save), "about" to HelpRoute.About, "licences" to HelpRoute.Licences, "licence-text" to HelpRoute.LicenceText("inter"),
        )
        for ((isDark, fontScale) in listOf(false to 1f, true to 1f, false to 2f)) {
            compose.runOnUiThread { dark = isDark; scale = fontScale }
            val name = (if (isDark) "dark" else "light") + (if (fontScale == 2f) "-200" else "")
            for ((page, route) in pages) {
                compose.runOnUiThread { navigation.open(route) }
                compose.waitForIdle()
                if (route is HelpRoute.LicenceText) waitFor("the licence text") { compose.onAllNodesWithText("Copyright (c) 2016 The Inter Project Authors", substring = true).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(300)
                compose.waitForIdle()
                // the top of the page is what the screenshot shows; then the foot of the page is reached by scrolling, so nothing is cut off at this text size
                shot("$page-$name")
                when (route) {
                    HelpRoute.Topics -> tag(HelpTags.ABOUT_ROW).reveal().assertIsDisplayed()
                    HelpRoute.About -> tag(HelpTags.ABOUT_MADE_BY).reveal().assertIsDisplayed()
                    is HelpRoute.Topic -> compose.onNodeWithText(text(R.string.help_save_5)).reveal().assertIsDisplayed()
                    HelpRoute.Licences -> tag(HelpTags.licence(LicenceCatalogue.LIBRARIES)).reveal().assertIsDisplayed()
                    else -> Unit
                }
            }
        }
    }
}
